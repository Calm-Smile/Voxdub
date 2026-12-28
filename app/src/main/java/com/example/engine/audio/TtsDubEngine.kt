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
)

data class TtsEngineState(
    val isReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val activeEngineLabel: String = "Initializing…",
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

    fun initializeEngine() {
        runCatching { tts?.shutdown() }
        tts = TextToSpeech(appContext) { status ->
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
            val label = buildString {
                append(locale.getDisplayName(Locale.ENGLISH).ifBlank { locale.toLanguageTag() })
                if (voice.name.contains("female", true) || voice.name.contains("-f-", true)) append(" • Soft/High")
                else if (voice.name.contains("male", true) || voice.name.contains("-m-", true)) append(" • Deep/Low")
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
            )
        }.sortedWith(
            compareByDescending<TtsVoiceInfo> { it.isArabic }
                .thenByDescending { it.languageCode == "ja" || it.languageCode == "en" }
                .thenByDescending { it.isOffline }
                .thenByDescending { it.quality }
                .thenBy { it.localeTag }
        )

        val hasOfflineArabic = mapped.any { it.isArabic && it.isOffline }
        val enginePkg = runCatching { engine.defaultEngine.orEmpty() }.getOrDefault("")
        val shortEngineName = enginePkg.substringAfterLast('.').ifBlank { "Native TTS" }
        _state.value = _state.value.copy(
            isReady = true,
            activeEngineLabel = shortEngineName,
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
     * Exact-position subtitle sync trigger with per-cue intonation blending.
     * Combines the speaker's matched base pitch/rate with that specific cue's analyzed
     * vocal Hz and RMS energy so emotional/excited lines lift and calm lines soften naturally.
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
            val speaker = speakersByLabel[activeCue.speakerLabel]
            val spokenText = if (preserveHarakat) activeCue.text else ArabicTextUtils.stripHarakat(activeCue.text)
            val cueDurationMs = (activeCue.endMs - activeCue.startMs).coerceAtLeast(450L)

            val basePitch = speaker?.pitchMultiplier ?: 1.0f
            val baseRate = speaker?.rateMultiplier ?: 1.0f
            // Subtle per-cue intonation blending when YIN audio profiling analyzed this line
            val cuePitchDelta = if (activeCue.detectedPitchHz != null && speaker?.estimatedPitchHz != null && speaker.estimatedPitchHz > 50f) {
                ((activeCue.detectedPitchHz / speaker.estimatedPitchHz) - 1f).coerceIn(-0.14f, 0.14f)
            } else 0f
            val finalPitch = (basePitch * (1f + cuePitchDelta)).coerceIn(0.62f, 1.50f)
            val finalRate = if (fitRateToCue) {
                estimateFitRate(spokenText, cueDurationMs, baseRate)
            } else baseRate

            _state.value = _state.value.copy(
                activeCueId = activeCue.id,
                lastSpokenText = spokenText,
                lastSpeakerLabel = activeCue.speakerLabel,
            )

            if (!suppressSpeak) {
                speakInternal(
                    text = spokenText,
                    languageCode = activeCue.languageCode,
                    preferredVoiceName = speaker?.voiceName,
                    preferredLocaleTag = speaker?.localeTag,
                    pitch = finalPitch,
                    rate = finalRate,
                    offlineOnly = offlineOnly,
                    flushQueue = true,
                )
            }
        }
        return activeCue
    }

    fun speakDirect(
        text: String,
        speakerLabel: String = "Voice",
        languageCode: String? = null,
        pitch: Float = 1.0f,
        rate: Float = 1.0f,
        voiceName: String? = null,
        offlineOnly: Boolean = true,
        preserveHarakat: Boolean = true,
        flushQueue: Boolean = true,
    ) {
        val processed = if (preserveHarakat) text else ArabicTextUtils.stripHarakat(text)
        if (processed.isBlank()) return
        val detectedLang = languageCode ?: ArabicTextUtils.detectLanguageCode(processed)
        _state.value = _state.value.copy(
            lastSpokenText = processed,
            lastSpeakerLabel = speakerLabel,
        )
        speakInternal(
            text = processed,
            languageCode = detectedLang,
            preferredVoiceName = voiceName,
            preferredLocaleTag = null,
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
    ) {
        speakDirect(
            text = sampleText,
            speakerLabel = speaker.label,
            languageCode = ArabicTextUtils.detectLanguageCode(sampleText),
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
            offlineOnly = offlineOnly,
        )
        if (selectedVoice != null) {
            runCatching { engine.voice = selectedVoice }
        } else {
            val targetLocale = Locale.forLanguageTag(if (languageCode == "ar") "ar" else languageCode)
            runCatching { engine.language = targetLocale }
        }

        engine.setPitch(pitch.coerceIn(0.6f, 1.6f))
        engine.setSpeechRate(rate.coerceIn(0.6f, 1.85f))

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
        }
        if (!preferredLocaleTag.isNullOrBlank()) {
            candidates.firstOrNull { it.locale?.toLanguageTag().equals(preferredLocaleTag, true) }?.let { return it }
        }
        return candidates.maxByOrNull { it.quality }
    }

    private fun estimateFitRate(text: String, durationMs: Long, baseRate: Float): Float {
        val unharakated = ArabicTextUtils.stripHarakat(text)
        val charsPerSec = when {
            ArabicTextUtils.containsArabic(unharakated) -> 11.0f
            ArabicTextUtils.detectLanguageCode(unharakated) == "ja" -> 7.2f
            else -> 14.5f
        }
        val estimatedMs = ((unharakated.length / charsPerSec) * 1000f).coerceAtLeast(450f)
        val ratio = estimatedMs / durationMs.toFloat()
        val adjusted = if (ratio > 1.15f) {
            (baseRate * ratio.coerceAtMost(1.55f))
        } else {
            baseRate
        }
        return adjusted.coerceIn(0.75f, 1.75f)
    }
}
