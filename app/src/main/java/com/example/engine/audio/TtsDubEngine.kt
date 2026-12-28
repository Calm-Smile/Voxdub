package com.example.engine.audio

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.data.db.SpeakerProfileEntity
import com.example.data.db.SubtitleCueEntity
import com.example.engine.subtitle.ArabicTextUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

data class TtsVoiceInfo(
    val name: String,
    val displayName: String,
    val localeTag: String,
    val languageCode: String,
    val isOffline: Boolean,
    val isArabic: Boolean,
    val quality: Int,
    val isHighQuality: Boolean = quality >= Voice.QUALITY_HIGH,
    val genderHint: String = "neutral", // "male", "female", "neutral"
)

data class TtsEngineInfo(
    val packageName: String,
    val label: String,
)

data class TtsEngineState(
    val isReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val activeEngineLabel: String = "Initializing…",
    val activeEnginePackage: String = "",
    val availableEngines: List<TtsEngineInfo> = emptyList(),
    val activeCueId: Long? = null,
    val lastSpokenText: String = "",
    val lastSpeakerLabel: String = "",
    val voices: List<TtsVoiceInfo> = emptyList(),
    val hasOfflineArabicVoice: Boolean = false,
    val statusNote: String? = null,
)

class TtsDubEngine(context: Context) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private val rawVoicesByName = mutableMapOf<String, Voice>()
    private var lastTriggeredCueId: Long? = null

    private val _state = MutableStateFlow(TtsEngineState())
    val state: StateFlow<TtsEngineState> = _state.asStateFlow()

    init {
        initializeEngine()
    }

    fun initializeEngine(enginePackage: String? = null) {
        runCatching { tts?.shutdown() }
        val listener = TextToSpeech.OnInitListener { status ->
            if (status == TextToSpeech.SUCCESS) {
                configureEngine()
            } else {
                _state.value = _state.value.copy(
                    isReady = false,
                    activeEngineLabel = "Unavailable",
                    statusNote = "No native TTS engine responded. Install or enable Speech Services in Android Settings.",
                )
            }
        }
        tts = if (!enginePackage.isNullOrBlank()) {
            TextToSpeech(appContext, listener, enginePackage)
        } else {
            TextToSpeech(appContext, listener)
        }
    }

    fun switchEngine(enginePackage: String) {
        if (enginePackage.isBlank()) return
        _state.value = _state.value.copy(isReady = false, activeEngineLabel = "Switching…")
        initializeEngine(enginePackage)
    }

    private fun configureEngine() {
        val engine = tts ?: return
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _state.value = _state.value.copy(isSpeaking = true)
            }

            override fun onDone(utteranceId: String?) {
                _state.value = _state.value.copy(isSpeaking = false)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                _state.value = _state.value.copy(isSpeaking = false)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                _state.value = _state.value.copy(isSpeaking = false)
            }
        })
        refreshVoices()
    }

    fun refreshVoices() {
        val engine = tts ?: return
        val voiceList = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        rawVoicesByName.clear()
        val mapped = voiceList.mapNotNull { voice ->
            val locale = voice.locale ?: return@mapNotNull null
            rawVoicesByName[voice.name] = voice
            val lang = locale.language.lowercase(Locale.ROOT)
            val isOffline = !voice.isNetworkConnectionRequired
            val isArabic = lang == "ar"
            val lowerName = voice.name.lowercase(Locale.ROOT)
            val gender = inferGenderHint(lowerName)
            val isNeuralLike = lowerName.contains("neural") ||
                lowerName.contains("wavenet") ||
                lowerName.contains("enhanced") ||
                lowerName.contains("studio") ||
                voice.quality >= Voice.QUALITY_HIGH
            val shortTag = lowerName.substringAfter("-x-", "").substringBefore("-local").substringBefore("-network")
                .takeIf { it.isNotBlank() && it.length <= 6 }
            val label = buildString {
                append(locale.getDisplayName(Locale.ENGLISH).ifBlank { locale.toLanguageTag() })
                if (shortTag != null) append(" (${shortTag.uppercase(Locale.ROOT)})")
                when (gender) {
                    "female" -> append(" • Bright/Female")
                    "male" -> append(" • Deep/Male")
                }
                if (isNeuralLike) append(" • HD")
                append(if (isOffline) " • Offline" else " • Online")
            }
            TtsVoiceInfo(
                name = voice.name,
                displayName = label,
                localeTag = locale.toLanguageTag(),
                languageCode = lang,
                isOffline = isOffline,
                isArabic = isArabic,
                quality = voice.quality,
                isHighQuality = isNeuralLike,
                genderHint = gender,
            )
        }.sortedWith(
            compareByDescending<TtsVoiceInfo> { it.isArabic }
                .thenByDescending { it.languageCode == "ja" || it.languageCode == "en" }
                .thenByDescending { it.isOffline }
                .thenByDescending { it.isHighQuality }
                .thenByDescending { it.quality }
                .thenBy { it.name }
        )

        val hasOfflineArabic = mapped.any { it.isArabic && it.isOffline }
        val enginePkg = runCatching { engine.defaultEngine.orEmpty() }.getOrDefault("")
        val shortEngineName = enginePkg.substringAfterLast('.').ifBlank { "Native TTS" }
        val enginesList = runCatching {
            engine.engines.orEmpty().map { info ->
                TtsEngineInfo(
                    packageName = info.name,
                    label = info.label?.takeIf { it.isNotBlank() } ?: info.name.substringAfterLast('.'),
                )
            }
        }.getOrDefault(emptyList())
        _state.value = _state.value.copy(
            isReady = true,
            activeEngineLabel = shortEngineName,
            activeEnginePackage = enginePkg,
            availableEngines = enginesList,
            voices = mapped,
            hasOfflineArabicVoice = hasOfflineArabic,
            statusNote = if (!hasOfflineArabic) {
                "No offline Arabic voice pack detected yet. Open System TTS Settings to download Arabic offline data."
            } else {
                null
            },
        )
    }

    /**
     * Exact-position subtitle sync trigger with natural per-cue prosody blending and
     * distinct per-speaker voice fallback so Speaker 1 & Speaker 2 never collapse
     * onto the exact same voice when multiple voices are installed.
     */
    fun onPlaybackTick(
        positionMs: Long,
        cues: List<SubtitleCueEntity>,
        speakersByLabel: Map<String, SpeakerProfileEntity>,
        preserveHarakat: Boolean,
        offlineOnly: Boolean,
        fitRateToCue: Boolean,
        suppressSpeak: Boolean = false,
    ): SubtitleCueEntity? {
        if (cues.isEmpty()) return null
        val activeCue = cues.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs }
        if (activeCue == null) {
            if (_state.value.activeCueId != null) {
                _state.value = _state.value.copy(activeCueId = null)
            }
            return null
        }

        if (activeCue.id != lastTriggeredCueId) {
            lastTriggeredCueId = activeCue.id
            val orderedLabels = speakersByLabel.keys.toList()
            val speakerIndex = orderedLabels.indexOf(activeCue.speakerLabel).coerceAtLeast(0)
            val speaker = speakersByLabel[activeCue.speakerLabel]
            val rawSpoken = if (preserveHarakat) activeCue.text else ArabicTextUtils.stripHarakat(activeCue.text)
            val spokenText = prepareTextForNaturalTts(rawSpoken)
            val cueDurationMs = (activeCue.endMs - activeCue.startMs).coerceAtLeast(450L)

            val basePitch = speaker?.pitchMultiplier ?: 1.0f
            val baseRate = speaker?.rateMultiplier ?: 1.0f
            // Subtle per-cue intonation blending (kept conservative so TTS never sounds metallic/robotic)
            val cuePitchDelta = if (activeCue.detectedPitchHz != null && speaker?.estimatedPitchHz != null && speaker.estimatedPitchHz > 50f) {
                ((activeCue.detectedPitchHz / speaker.estimatedPitchHz) - 1f).coerceIn(-0.08f, 0.08f)
            } else 0f
            val questionLift = if (spokenText.endsWith("?") || spokenText.endsWith("؟")) 0.03f else 0f
            val finalPitch = (basePitch * (1f + cuePitchDelta) + questionLift).coerceIn(0.74f, 1.32f)
            val finalRate = if (fitRateToCue) {
                estimateFitRate(spokenText, cueDurationMs, baseRate)
            } else baseRate

            _state.value = _state.value.copy(
                activeCueId = activeCue.id,
                lastSpokenText = rawSpoken,
                lastSpeakerLabel = activeCue.speakerLabel,
            )

            if (!suppressSpeak && spokenText.isNotBlank()) {
                speakInternal(
                    text = spokenText,
                    languageCode = activeCue.languageCode,
                    preferredVoiceName = speaker?.voiceName,
                    preferredLocaleTag = speaker?.localeTag,
                    speakerIndex = speakerIndex,
                    pitch = finalPitch,
                    rate = finalRate,
                    offlineOnly = offlineOnly,
                    flushQueue = true,
                )
            }
        }
        return if (activeCue.text.isBlank()) null else activeCue
    }

    fun speakDirect(
        text: String,
        speakerLabel: String = "Voice",
        languageCode: String? = null,
        speakerIndex: Int = 0,
        pitch: Float = 1.0f,
        rate: Float = 1.0f,
        voiceName: String? = null,
        offlineOnly: Boolean = true,
        preserveHarakat: Boolean = true,
        flushQueue: Boolean = true,
    ) {
        val processed = if (preserveHarakat) text else ArabicTextUtils.stripHarakat(text)
        val naturalText = prepareTextForNaturalTts(processed)
        if (naturalText.isBlank()) return
        val detectedLang = languageCode ?: ArabicTextUtils.detectLanguageCode(processed)
        _state.value = _state.value.copy(
            lastSpokenText = processed,
            lastSpeakerLabel = speakerLabel,
        )
        speakInternal(
            text = naturalText,
            languageCode = detectedLang,
            preferredVoiceName = voiceName,
            preferredLocaleTag = null,
            speakerIndex = speakerIndex,
            pitch = pitch,
            rate = rate,
            offlineOnly = offlineOnly,
            flushQueue = flushQueue,
        )
    }

    fun previewSpeaker(
        speaker: SpeakerProfileEntity,
        sampleText: String,
        offlineOnly: Boolean,
        preserveHarakat: Boolean,
        speakerIndex: Int = 0,
    ) {
        speakDirect(
            text = sampleText,
            speakerLabel = speaker.label,
            languageCode = ArabicTextUtils.detectLanguageCode(sampleText),
            speakerIndex = speakerIndex,
            pitch = speaker.pitchMultiplier,
            rate = speaker.rateMultiplier,
            voiceName = speaker.voiceName,
            offlineOnly = offlineOnly,
            preserveHarakat = preserveHarakat,
            flushQueue = true,
        )
    }

    fun resetSyncCursor() {
        lastTriggeredCueId = null
        stopSpeaking()
    }

    fun stopSpeaking() {
        runCatching { tts?.stop() }
        _state.value = _state.value.copy(isSpeaking = false, activeCueId = null)
    }

    fun shutdown() {
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
    }

    private fun speakInternal(
        text: String,
        languageCode: String,
        preferredVoiceName: String?,
        preferredLocaleTag: String?,
        speakerIndex: Int,
        pitch: Float,
        rate: Float,
        offlineOnly: Boolean,
        flushQueue: Boolean,
    ) {
        val engine = tts ?: return
        if (!_state.value.isReady) return

        val selectedVoice = resolveBestVoice(
            languageCode = languageCode,
            preferredVoiceName = preferredVoiceName,
            preferredLocaleTag = preferredLocaleTag,
            speakerIndex = speakerIndex,
            offlineOnly = offlineOnly,
        )
        if (selectedVoice != null) {
            runCatching { engine.voice = selectedVoice }
        } else {
            val targetLocale = Locale.forLanguageTag(if (languageCode == "ar") "ar" else languageCode)
            runCatching { engine.language = targetLocale }
        }

        // Clamp pitch and rate gently to avoid robotic formant distortion
        engine.setPitch(pitch.coerceIn(0.70f, 1.38f))
        engine.setSpeechRate(rate.coerceIn(0.72f, 1.65f))

        val queueMode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val utteranceId = "vox_${UUID.randomUUID()}"
        engine.speak(text, queueMode, params, utteranceId)
    }

    private fun resolveBestVoice(
        languageCode: String,
        preferredVoiceName: String?,
        preferredLocaleTag: String?,
        speakerIndex: Int,
        offlineOnly: Boolean,
    ): Voice? {
        if (!preferredVoiceName.isNullOrBlank()) {
            val exact = rawVoicesByName[preferredVoiceName]
            if (exact != null && (!offlineOnly || !exact.isNetworkConnectionRequired)) {
                return exact
            }
        }
        val candidates = rawVoicesByName.values.filter { voice ->
            val langMatches = voice.locale?.language?.equals(languageCode, ignoreCase = true) == true
            langMatches && (!offlineOnly || !voice.isNetworkConnectionRequired)
        }.sortedWith(
            compareByDescending<Voice> { it.quality }
                .thenByDescending { v ->
                    val n = v.name.lowercase(Locale.ROOT)
                    if (n.contains("neural") || n.contains("wavenet") || n.contains("enhanced")) 1 else 0
                }
                .thenBy { it.name }
        )

        if (candidates.isEmpty()) return null
        if (!preferredLocaleTag.isNullOrBlank()) {
            val localeMatches = candidates.filter { it.locale?.toLanguageTag().equals(preferredLocaleTag, true) }
            if (localeMatches.isNotEmpty()) {
                return localeMatches[speakerIndex % localeMatches.size]
            }
        }
        // Deterministically pick a different voice per speakerIndex when multiple voices exist!
        return candidates[speakerIndex % candidates.size]
    }

    private fun prepareTextForNaturalTts(text: String): String {
        return text
            .replace(Regex("\\.{2,}|…"), ", ")
            .replace(Regex("\\s*[—–]\\s*"), ", ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun estimateFitRate(text: String, durationMs: Long, baseRate: Float): Float {
        val unharakated = ArabicTextUtils.stripHarakat(text)
        val charsPerSec = when {
            ArabicTextUtils.containsArabic(unharakated) -> 11.2f
            ArabicTextUtils.detectLanguageCode(unharakated) == "ja" -> 7.2f
            else -> 14.5f
        }
        val estimatedMs = ((unharakated.length / charsPerSec) * 1000f).coerceAtLeast(450f)
        val ratio = estimatedMs / durationMs.toFloat()
        val adjusted = if (ratio > 1.18f) {
            (baseRate * ratio.coerceAtMost(1.38f))
        } else {
            baseRate
        }
        return adjusted.coerceIn(0.78f, 1.55f)
    }

    companion object {
        internal fun inferGenderHint(lowerVoiceName: String): String = when {
            lowerVoiceName.contains("female") ||
                lowerVoiceName.contains("-f-") ||
                lowerVoiceName.contains("sfg") ||
                lowerVoiceName.contains("iob") ||
                lowerVoiceName.contains("tpf") ||
                lowerVoiceName.contains("tpc") ||
                lowerVoiceName.contains("arc") ||
                lowerVoiceName.contains("arz") ||
                lowerVoiceName.contains("jab") ||
                lowerVoiceName.contains("jac") -> "female"
            lowerVoiceName.contains("male") ||
                lowerVoiceName.contains("-m-") ||
                lowerVoiceName.contains("sfb") ||
                lowerVoiceName.contains("iom") ||
                lowerVoiceName.contains("tpd") ||
                lowerVoiceName.contains("ard") ||
                lowerVoiceName.contains("are") ||
                lowerVoiceName.contains("jad") ||
                lowerVoiceName.contains("htm") -> "male"
            else -> "neutral"
        }

        /**
         * Assigns distinct, highest-quality voices across speakers whenever multiple voices
         * exist for [languageCode], matching gender/register hints first and never reusing a
         * voice already assigned to another speaker unless all voices are exhausted.
         */
        fun assignDistinctVoices(
            speakers: List<SpeakerProfileEntity>,
            availableVoices: List<TtsVoiceInfo>,
            languageCode: String,
            offlineOnly: Boolean = true,
        ): List<SpeakerProfileEntity> {
            val pool = availableVoices
                .filter { v ->
                    v.languageCode.equals(languageCode, ignoreCase = true) &&
                        (!offlineOnly || v.isOffline)
                }
                .sortedWith(
                    compareByDescending<TtsVoiceInfo> { it.isHighQuality }
                        .thenByDescending { it.quality }
                        .thenBy { it.name }
                )
            if (pool.isEmpty()) return speakers

            val usedNames = mutableSetOf<String>()
            return speakers.mapIndexed { idx, speaker ->
                val wantsFemale = wantsHigherVoice(speaker, idx)
                val unused = pool.filterNot { it.name in usedNames }
                val searchPool = unused.ifEmpty { pool }

                val genderMatched = searchPool.firstOrNull { v ->
                    if (wantsFemale) v.genderHint == "female" else v.genderHint == "male"
                }
                val chosen = genderMatched ?: searchPool[idx % searchPool.size]
                usedNames.add(chosen.name)

                speaker.copy(
                    voiceName = speaker.voiceName?.takeIf { existing -> pool.any { it.name == existing } } ?: chosen.name,
                    localeTag = speaker.localeTag ?: chosen.localeTag,
                )
            }
        }

        fun assignDistinctVoicesForced(
            speakers: List<SpeakerProfileEntity>,
            availableVoices: List<TtsVoiceInfo>,
            languageCode: String,
            offlineOnly: Boolean = true,
        ): List<SpeakerProfileEntity> {
            val pool = availableVoices
                .filter { v ->
                    v.languageCode.equals(languageCode, ignoreCase = true) &&
                        (!offlineOnly || v.isOffline)
                }
                .sortedWith(
                    compareByDescending<TtsVoiceInfo> { it.isHighQuality }
                        .thenByDescending { it.quality }
                        .thenBy { it.name }
                )
            if (pool.isEmpty()) return speakers

            val usedNames = mutableSetOf<String>()
            return speakers.mapIndexed { idx, speaker ->
                val wantsFemale = wantsHigherVoice(speaker, idx)
                val unused = pool.filterNot { it.name in usedNames }
                val searchPool = unused.ifEmpty { pool }

                val genderMatched = searchPool.firstOrNull { v ->
                    if (wantsFemale) v.genderHint == "female" else v.genderHint == "male"
                }
                val chosen = genderMatched ?: searchPool[idx % searchPool.size]
                usedNames.add(chosen.name)

                speaker.copy(
                    voiceName = chosen.name,
                    localeTag = chosen.localeTag,
                )
            }
        }

        private fun wantsHigherVoice(speaker: SpeakerProfileEntity, idx: Int): Boolean {
            if (speaker.estimatedPitchHz != null) return speaker.estimatedPitchHz >= 175f
            val lower = speaker.label.lowercase(Locale.ROOT)
            return when {
                lower.contains("woman") || lower.contains("female") || lower.contains("girl") ||
                    lower.contains("mom") || lower.contains("mother") || lower.contains("سارة") ||
                    lower.contains("ليلى") || lower.contains("نورة") || lower.contains("الأم") -> true
                lower.contains("man") || lower.contains("male") || lower.contains("father") ||
                    lower.contains("dad") || lower.contains("narrator") || lower.contains("الراوي") ||
                    lower.contains("عمر") || lower.contains("أحمد") || lower.contains("خالد") -> false
                else -> idx % 2 == 1
            }
        }
    }
}
