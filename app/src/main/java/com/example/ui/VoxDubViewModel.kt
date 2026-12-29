package com.example.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.db.SpeakerProfileEntity
import com.example.data.db.SubtitleCueEntity
import com.example.data.db.VideoProjectEntity
import com.example.data.preferences.UserSettings
import com.example.engine.audio.TtsEngineState
import com.example.engine.subtitle.TonePreset
import com.example.engine.translate.TranslatorState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class PlaybackMode(val label: String) {
    SUBTITLE_DUB("Subtitle Dub"),
    SCREEN_OCR("Screen OCR"),
    VOICE_TRANSLATE("Voice Translate"),
}

data class VoxDubUiState(
    val projects: List<VideoProjectEntity> = emptyList(),
    val activeProject: VideoProjectEntity? = null,
    val activeCues: List<SubtitleCueEntity> = emptyList(),
    val activeSpeakers: List<SpeakerProfileEntity> = emptyList(),
    val settings: UserSettings = UserSettings(),
    val ttsState: TtsEngineState = TtsEngineState(),
    val translatorState: TranslatorState = TranslatorState(),
    val playbackMode: PlaybackMode = PlaybackMode.SUBTITLE_DUB,
    val ocrActive: Boolean = false,
    val lastOcrText: String = "",
    val lastOcrTranslatedText: String = "",
    val ocrFramesScanned: Int = 0,
    val ocrStatusNote: String? = null,
    val isAnalyzingPitch: Boolean = false,
    val statusBanner: String? = null,
    val searchQuery: String = "",
)

@OptIn(ExperimentalCoroutinesApi::class)
class VoxDubViewModel(private val container: AppContainer) : ViewModel() {

    private val selectedProjectId = MutableStateFlow<Long?>(null)
    private val playbackMode = MutableStateFlow(PlaybackMode.SUBTITLE_DUB)
    private val ocrActive = MutableStateFlow(false)
    private val lastOcrText = MutableStateFlow("")
    private val lastOcrTranslatedText = MutableStateFlow("")
    private val ocrFramesScanned = MutableStateFlow(0)
    private val ocrStatusNote = MutableStateFlow<String?>(null)
    private val isAnalyzingPitch = MutableStateFlow(false)
    private val statusBanner = MutableStateFlow<String?>(null)
    private val searchQuery = MutableStateFlow("")
    private var lastPersistedPosMs = -1L
    private var lastPrefetchedAnchorId: Long? = null
    private val inFlightTranslations = mutableSetOf<String>()
    private val liveSubtitleOffsetMs = MutableStateFlow<Int?>(null)
    private var stripJob: Job? = null

    private val activeProjectFlow = selectedProjectId.flatMapLatest { id ->
        if (id == null) flowOf(null) else container.repository.observeProject(id)
    }
    private val activeCuesFlow = selectedProjectId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else container.repository.observeCues(id)
    }
    private val activeSpeakersFlow = selectedProjectId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else container.repository.observeSpeakers(id)
    }

    private val metaFlow = combine(
        playbackMode,
        ocrActive,
        lastOcrText,
        lastOcrTranslatedText,
        isAnalyzingPitch,
    ) { mode, ocr, ocrTxt, ocrTrans, analyzing ->
        MetaState(mode, ocr, ocrTxt, ocrTrans, analyzing)
    }

    private val ocrMetaFlow = combine(
        ocrFramesScanned,
        ocrStatusNote,
    ) { frames, note -> frames to note }

    private val effectiveSettingsFlow = combine(
        container.preferences.settingsFlow,
        liveSubtitleOffsetMs,
    ) { prefs, liveOffset ->
        if (liveOffset != null) prefs.copy(subtitleOffsetMs = liveOffset) else prefs
    }

    private val coreDataFlow = combine(
        container.repository.projectsFlow,
        activeProjectFlow,
        activeCuesFlow,
        activeSpeakersFlow,
        effectiveSettingsFlow,
    ) { projects, active, cues, speakers, settings ->
        CoreData(projects, active, cues, speakers, settings)
    }

    private val engineFlow = combine(
        container.ttsEngine.state,
        container.voiceTranslator.state,
        statusBanner,
        searchQuery,
    ) { tts, translator, banner, query ->
        EngineSlice(tts, translator, banner, query)
    }

    val uiState: StateFlow<VoxDubUiState> = combine(
        coreDataFlow,
        metaFlow,
        ocrMetaFlow,
        engineFlow,
    ) { core, meta, ocrMeta, engine ->
        VoxDubUiState(
            projects = core.projects,
            activeProject = core.active ?: core.projects.firstOrNull(),
            activeCues = core.cues,
            activeSpeakers = core.speakers,
            settings = core.settings,
            ttsState = engine.tts,
            translatorState = engine.translator,
            playbackMode = meta.mode,
            ocrActive = meta.ocrActive,
            lastOcrText = meta.lastOcrText,
            lastOcrTranslatedText = meta.lastOcrTranslatedText,
            ocrFramesScanned = ocrMeta.first,
            ocrStatusNote = ocrMeta.second,
            isAnalyzingPitch = meta.isAnalyzingPitch,
            statusBanner = engine.statusBanner,
            searchQuery = engine.searchQuery,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = VoxDubUiState(),
    )

    init {
        viewModelScope.launch {
            container.voiceTranslator.refreshDownloadedModels()
            container.repository.projectsFlow.collect { list ->
                if (selectedProjectId.value == null && list.isNotEmpty()) {
                    selectedProjectId.value = list.first().id
                }
            }
        }
    }

    fun selectProject(projectId: Long) {
        if (selectedProjectId.value != projectId) {
            container.ttsEngine.resetSyncCursor()
            container.ocrReader.reset()
            lastOcrText.value = ""
            lastOcrTranslatedText.value = ""
            ocrFramesScanned.value = 0
            ocrStatusNote.value = null
            lastPersistedPosMs = -1L
            selectedProjectId.value = projectId
        }
    }

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun clearBanner() {
        statusBanner.value = null
    }

    fun importVideo(uri: Uri, onReady: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = container.repository.importVideoUri(uri)
            selectedProjectId.value = id
            statusBanner.value = "Video added. Attach SRT/VTT/ASS subtitles, run Screen OCR, or strip video audio."
            onReady(id)
        }
    }

    fun attachSubtitle(projectId: Long, uri: Uri) {
        viewModelScope.launch {
            val state = uiState.value
            val result = container.repository.attachSubtitleUri(
                projectId = projectId,
                subtitleUri = uri,
                preserveHarakat = state.settings.preserveArabicHarakat,
                availableVoices = state.ttsState.voices,
                offlineOnly = state.settings.offlineVoicesOnly,
            )
            result.onSuccess { count ->
                container.ttsEngine.resetSyncCursor()
                statusBanner.value = "Loaded $count cues. Profiling speaker pitch & tone from video audio…"
                // Automatically analyze original speaker pitch/tone when a local video is attached
                val project = uiState.value.projects.firstOrNull { it.id == projectId }
                if (project != null && project.uriString.isNotBlank()) {
                    isAnalyzingPitch.value = true
                    val voiceLang = if (state.settings.autoTranslateSubtitles) state.settings.translateTargetLang else null
                    val summary = container.repository.analyzeProjectPitch(
                        projectId = projectId,
                        availableVoices = uiState.value.ttsState.voices,
                        targetVoiceLanguage = voiceLang,
                        offlineOnly = state.settings.offlineVoicesOnly,
                    )
                    statusBanner.value = "Loaded $count cues • ${summary.message}"
                    isAnalyzingPitch.value = false
                }
            }.onFailure { err ->
                statusBanner.value = err.localizedMessage ?: "Failed to parse subtitle file."
            }
        }
    }

    fun loadArabicDemoScript(onReady: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val state = uiState.value
            val id = container.repository.createArabicDemoScript(
                preserveHarakat = state.settings.preserveArabicHarakat,
                availableVoices = state.ttsState.voices,
                offlineOnly = state.settings.offlineVoicesOnly,
            )
            selectedProjectId.value = id
            playbackMode.value = PlaybackMode.SUBTITLE_DUB
            statusBanner.value = "Loaded multi-speaker Arabic harakat studio demo."
            onReady(id)
        }
    }

    fun deleteProject(projectId: Long) {
        viewModelScope.launch {
            if (selectedProjectId.value == projectId) {
                container.ttsEngine.resetSyncCursor()
                selectedProjectId.value = null
            }
            container.repository.deleteProject(projectId)
            statusBanner.value = "Removed video project from offline library."
        }
    }

    fun setPlaybackMode(mode: PlaybackMode) {
        playbackMode.value = mode
        if (mode != PlaybackMode.SCREEN_OCR) {
            ocrActive.value = false
        }
        if (mode != PlaybackMode.VOICE_TRANSLATE) {
            container.voiceTranslator.stopLiveListening()
        }
        container.ttsEngine.resetSyncCursor()
    }

    fun toggleOcrActive(active: Boolean) {
        ocrActive.value = active
        if (!active) {
            container.ocrReader.reset()
            ocrStatusNote.value = null
        } else {
            ocrStatusNote.value = "Scanning crop band…"
        }
    }

    fun onVideoPositionTick(positionMs: Long, isPlaying: Boolean) {
        val state = uiState.value
        val project = state.activeProject ?: return
        if (!isPlaying || state.playbackMode != PlaybackMode.SUBTITLE_DUB) return

        // Manual sync offset: negative = fire earlier, positive = fire later
        val syncedPosMs = (positionMs - state.settings.subtitleOffsetMs.toLong()).coerceAtLeast(0L)
        val speakersMap = state.activeSpeakers.associateBy { it.label }
        val targetLang = state.settings.translateTargetLang
        val needsTranslation = state.settings.autoTranslateSubtitles &&
            !state.settings.translateSourceLang.equals(targetLang, ignoreCase = true)

        // Proactively pre-translate upcoming cues so voice speaks with ZERO lag when cue arrives
        if (needsTranslation) {
            prefetchUpcomingTranslations(syncedPosMs, state.activeCues, targetLang)
        }

        val activeAtPos = state.activeCues.firstOrNull { syncedPosMs >= it.startMs && syncedPosMs < it.endMs }
        val cueNeedsTrans = activeAtPos != null && needsTranslation &&
            !activeAtPos.languageCode.equals(targetLang, ignoreCase = true)

        val cue = container.ttsEngine.onPlaybackTick(
            positionMs = syncedPosMs,
            cues = state.activeCues,
            speakersByLabel = speakersMap,
            preserveHarakat = state.settings.preserveArabicHarakat,
            offlineOnly = state.settings.offlineVoicesOnly,
            fitRateToCue = state.settings.fitSpeechRateToCue,
            // Suppress raw-source speech only while translating into another language
            suppressSpeak = cueNeedsTrans,
        )

        if (cue != null && needsTranslation && !cue.languageCode.equals(targetLang, ignoreCase = true)) {
            val sp = speakersMap[cue.speakerLabel]
            val spIdx = state.activeSpeakers.indexOfFirst { it.label == cue.speakerLabel }.coerceAtLeast(0)
            val cached = container.voiceTranslator.getCachedTranslation(cue.text, cue.languageCode, targetLang)
            if (cached != null) {
                // Instant zero-lag path from look-ahead cache!
                container.ttsEngine.speakDirect(
                    text = cached,
                    speakerLabel = cue.speakerLabel,
                    languageCode = targetLang,
                    speakerIndex = spIdx,
                    pitch = sp?.pitchMultiplier ?: 1.0f,
                    rate = sp?.rateMultiplier ?: 1.0f,
                    voiceName = sp?.voiceName,
                    offlineOnly = state.settings.offlineVoicesOnly,
                    preserveHarakat = state.settings.preserveArabicHarakat,
                    flushQueue = true,
                )
            } else {
                viewModelScope.launch {
                    val translated = container.voiceTranslator.translateOffline(
                        text = cue.text,
                        sourceCode = cue.languageCode,
                        targetCode = targetLang,
                    )
                    val spoken = translated ?: cue.text
                    container.ttsEngine.speakDirect(
                        text = spoken,
                        speakerLabel = cue.speakerLabel,
                        languageCode = if (translated != null) targetLang else cue.languageCode,
                        speakerIndex = spIdx,
                        pitch = sp?.pitchMultiplier ?: 1.0f,
                        rate = sp?.rateMultiplier ?: 1.0f,
                        voiceName = sp?.voiceName,
                        offlineOnly = state.settings.offlineVoicesOnly,
                        preserveHarakat = state.settings.preserveArabicHarakat,
                        flushQueue = true,
                    )
                }
            }
        }

        if (project.id > 0L && kotlin.math.abs(positionMs - lastPersistedPosMs) >= 1500L) {
            lastPersistedPosMs = positionMs
            viewModelScope.launch {
                container.repository.updatePlaybackPosition(project.id, positionMs)
            }
        }
    }

    private fun prefetchUpcomingTranslations(
        syncedPosMs: Long,
        cues: List<SubtitleCueEntity>,
        targetLang: String,
    ) {
        if (cues.isEmpty()) return
        val nextIdx = cues.indexOfFirst { it.endMs > syncedPosMs }
        if (nextIdx < 0) return
        val anchorId = cues[nextIdx].id
        if (anchorId == lastPrefetchedAnchorId) return
        lastPrefetchedAnchorId = anchorId

        val upcoming = cues.subList(nextIdx, (nextIdx + 6).coerceAtMost(cues.size))
            .filter { !it.languageCode.equals(targetLang, ignoreCase = true) }
        if (upcoming.isEmpty()) return

        viewModelScope.launch {
            for (c in upcoming) {
                if (container.voiceTranslator.getCachedTranslation(c.text, c.languageCode, targetLang) != null) continue
                val key = "${c.languageCode}->$targetLang|${c.text}"
                if (!inFlightTranslations.add(key)) continue
                try {
                    container.voiceTranslator.translateOffline(c.text, c.languageCode, targetLang)
                } finally {
                    inFlightTranslations.remove(key)
                }
            }
        }
    }

    fun persistPosition(projectId: Long, positionMs: Long, durationMs: Long = 0L) {
        lastPersistedPosMs = positionMs
        viewModelScope.launch {
            container.repository.updatePlaybackPosition(projectId, positionMs)
            if (durationMs > 0L) container.repository.updateDuration(projectId, durationMs)
        }
    }

    fun setSubtitleOffset(newOffsetMs: Int) {
        val clamped = newOffsetMs.coerceIn(-60_000, 60_000)
        // Update live flow synchronously so UI & active cue shift on the very next frame (0 ms lag)
        liveSubtitleOffsetMs.value = clamped
        lastPrefetchedAnchorId = null
        container.ttsEngine.resetSyncCursor()
        viewModelScope.launch {
            container.preferences.update { it.copy(subtitleOffsetMs = clamped) }
        }
    }

    fun onSeekPerformed() {
        container.ttsEngine.resetSyncCursor()
    }

    fun onPaused() {
        container.ttsEngine.stopSpeaking()
    }

    fun processOcrBitmap(bitmap: Bitmap, forceEmit: Boolean = false) {
        val state = uiState.value
        if (!forceEmit && (!state.ocrActive || state.playbackMode != PlaybackMode.SCREEN_OCR)) return
        viewModelScope.launch {
            val result = container.ocrReader.processFrame(
                frameBitmap = bitmap,
                cropTopFraction = state.settings.ocrCropTopFraction,
                cropBottomFraction = state.settings.ocrCropBottomFraction,
                scriptMode = state.settings.ocrScript,
                sourceLangHint = state.settings.translateSourceLang,
                forceEmit = forceEmit,
            )
            if (result == null) return@launch
            ocrFramesScanned.value = result.framesScanned
            if (result.confidenceNote != null) {
                ocrStatusNote.value = result.confidenceNote
            } else if (result.text.isNotBlank()) {
                val passLabel = if (result.usedHighContrastFallback) "high-contrast" else "direct"
                val scriptTag = if (result.detectedScript == "ja") "JA" else "EN"
                ocrStatusNote.value = "Frame #${result.framesScanned} • $scriptTag • $passLabel pass"
            }

            if (result.text.isNotBlank() && result.isNewLine) {
                lastOcrText.value = result.text
                val detectedSrc = if (result.detectedScript == "ja") "ja" else state.settings.translateSourceLang
                val sameLang = detectedSrc.equals(state.settings.translateTargetLang, ignoreCase = true)
                if (state.settings.autoTranslateSubtitles && !sameLang) {
                    val translated = container.voiceTranslator.translateOffline(
                        text = result.text,
                        sourceCode = detectedSrc,
                        targetCode = state.settings.translateTargetLang,
                    )
                    val toSpeak = translated ?: result.text
                    lastOcrTranslatedText.value = translated.orEmpty()
                    container.ttsEngine.speakDirect(
                        text = toSpeak,
                        speakerLabel = "Screen OCR",
                        languageCode = if (translated != null) state.settings.translateTargetLang else null,
                        offlineOnly = state.settings.offlineVoicesOnly,
                        preserveHarakat = state.settings.preserveArabicHarakat,
                        flushQueue = true,
                    )
                } else {
                    lastOcrTranslatedText.value = ""
                    container.ttsEngine.speakDirect(
                        text = result.text,
                        speakerLabel = "Screen OCR",
                        offlineOnly = state.settings.offlineVoicesOnly,
                        preserveHarakat = state.settings.preserveArabicHarakat,
                        flushQueue = true,
                    )
                }
            }
        }
    }

    /**
     * Strips the audio track directly from the active local video, isolates speech segments with VAD,
     * clusters speakers using YIN fundamental frequency (Hz), transcribes segments directly on
     * Android 13+ without the microphone, skips translation when source == target (direct same-language
     * conversion), or translates offline via ML Kit packs when different, then saves into Room.
     */
    fun cancelStripAudio() {
        stripJob?.cancel()
        stripJob = null
        container.videoAudioExtractor.cleanupTempFiles()
        container.voiceTranslator.updateStripProgress(
            isStripping = false,
            progressText = "Cancelled audio scan.",
        )
    }

    fun stripAndConvertVideoAudio() {
        val state = uiState.value
        val project = state.activeProject ?: return
        if (project.uriString.isBlank() || state.translatorState.isStrippingAudio) return

        stripJob?.cancel()
        stripJob = viewModelScope.launch {
            val srcLang = state.settings.translateSourceLang
            val tgtLang = state.settings.translateTargetLang
            val isSameLanguage = srcLang.equals(tgtLang, ignoreCase = true)

            try {
                container.voiceTranslator.updateStripProgress(true, "Opening full video audio track…")
                val stripResult = container.videoAudioExtractor.stripAndSegmentVideoAudio(
                    videoUriString = project.uriString,
                    onProgress = { msg -> container.voiceTranslator.updateStripProgress(true, msg) },
                )

                if (stripResult.segments.isEmpty()) {
                    container.voiceTranslator.updateStripProgress(
                        isStripping = false,
                        progressText = stripResult.message,
                        wavPath = null,
                        segmentCount = 0,
                    )
                    return@launch
                }

                val supportsDirectStt = container.voiceTranslator.supportsDirectFileTranscription()
                var transcribedCount = 0
                var translatedCount = 0
                var lastFatalSttError: String? = null
                var consecutiveFatalErrors = 0
                val finalTexts = MutableList(stripResult.segments.size) { "" }

                if (supportsDirectStt) {
                    var abortedStt = false
                    for (idx in stripResult.segments.indices) {
                        val seg = stripResult.segments[idx]
                        container.voiceTranslator.updateStripProgress(
                            true,
                            "Transcribing ${idx + 1}/${stripResult.segments.size} (${seg.speakerLabel})…",
                        )
                        val stt = container.voiceTranslator.transcribeStrippedPcmSegmentDetailed(seg.pcm16kFile, srcLang)
                        if (!stt.text.isNullOrBlank()) {
                            transcribedCount++
                            consecutiveFatalErrors = 0
                            if (isSameLanguage) {
                                finalTexts[idx] = stt.text
                                translatedCount++
                            } else {
                                val translated = container.voiceTranslator.translateOffline(stt.text, srcLang, tgtLang)
                                if (!translated.isNullOrBlank()) {
                                    translatedCount++
                                    finalTexts[idx] = translated
                                } else {
                                    finalTexts[idx] = stt.text
                                }
                            }
                        } else if (!stt.errorMessage.isNullOrBlank()) {
                            lastFatalSttError = stt.errorMessage
                            // Abort early on repeated systemic errors (missing pack / unsupported service)
                            // so we don't stall for minutes failing on hundreds of segments.
                            val isFatal = stt.errorCode == android.speech.SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                                stt.errorCode == android.speech.SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                                stt.errorCode == android.speech.SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT ||
                                stt.errorCode == android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                                stt.errorCode == android.speech.SpeechRecognizer.ERROR_AUDIO ||
                                stt.errorCode == android.speech.SpeechRecognizer.ERROR_CLIENT ||
                                stt.errorCode == android.speech.SpeechRecognizer.ERROR_SERVER_DISCONNECTED
                            if (isFatal) {
                                consecutiveFatalErrors++
                                if (transcribedCount == 0 && consecutiveFatalErrors >= 3) {
                                    abortedStt = true
                                    break
                                }
                            }
                        }
                        if (idx < stripResult.segments.lastIndex) {
                            delay(120L)
                        }
                    }
                    if (abortedStt) {
                        statusBanner.value = "Auto-transcription stopped: ${lastFatalSttError ?: "offline speech pack unavailable"}."
                    }
                }

                val savedCount = container.repository.saveStrippedTranscript(
                    projectId = project.id,
                    segments = stripResult.segments,
                    speakerPitchesHz = stripResult.speakerPitchesHz,
                    cueTexts = finalTexts,
                    languageCode = if (translatedCount > 0 || isSameLanguage) tgtLang else srcLang,
                    preserveHarakat = state.settings.preserveArabicHarakat,
                    availableVoices = state.ttsState.voices,
                    offlineOnly = state.settings.offlineVoicesOnly,
                )

                val speakerCount = stripResult.speakerPitchesHz.size.coerceAtLeast(1)
                val summary = when {
                    transcribedCount > 0 && isSameLanguage ->
                        "Found $savedCount segments across $speakerCount voice(s) and transcribed $transcribedCount line(s) (same-language)."
                    transcribedCount > 0 && translatedCount == 0 ->
                        "Transcribed $transcribedCount/$savedCount lines, but translation ($srcLang → $tgtLang) failed. Download both offline packs in Settings."
                    transcribedCount > 0 ->
                        "Found $savedCount segments across $speakerCount voice(s) • transcribed $transcribedCount & translated $translatedCount ($srcLang → $tgtLang)."
                    !supportsDirectStt ->
                        "Found $savedCount timed segments across $speakerCount voice(s). Direct file speech-to-text requires Android 13+; attach SRT/VTT/ASS subtitles or use Live Mic."
                    !lastFatalSttError.isNullOrBlank() ->
                        "Found $savedCount segments across $speakerCount voice(s), but speech-to-text returned: $lastFatalSttError. Attach SRT/VTT/ASS subtitles or download the offline $srcLang speech pack."
                    else ->
                        "Found $savedCount timed segments across $speakerCount voice(s), but no clear speech was recognized. Try installing the offline $srcLang speech pack in Android Settings or attaching subtitles."
                }

                container.voiceTranslator.updateStripProgress(
                    isStripping = false,
                    progressText = summary,
                    wavPath = null,
                    segmentCount = savedCount,
                )
                statusBanner.value = summary
                if (transcribedCount > 0) {
                    playbackMode.value = PlaybackMode.SUBTITLE_DUB
                }
            } finally {
                container.videoAudioExtractor.cleanupTempFiles()
                stripJob = null
            }
        }
    }

    fun startVoiceTranslation() {
        val state = uiState.value
        val srcLang = state.settings.translateSourceLang
        val tgtLang = state.settings.translateTargetLang
        val isSameLang = srcLang.equals(tgtLang, ignoreCase = true)

        container.voiceTranslator.startLiveListening(sourceCode = srcLang) { spokenText, estPitch, estRate ->
            viewModelScope.launch {
                val outputText = if (isSameLang) {
                    spokenText
                } else {
                    container.voiceTranslator.translateOffline(spokenText, srcLang, tgtLang)
                }
                if (!outputText.isNullOrBlank()) {
                    container.voiceTranslator.updateLiveTranslated(outputText)
                    container.ttsEngine.speakDirect(
                        text = outputText,
                        speakerLabel = if (isSameLang) "Live Dub" else "Live Translate",
                        languageCode = tgtLang,
                        pitch = estPitch,
                        rate = estRate,
                        offlineOnly = state.settings.offlineVoicesOnly,
                        preserveHarakat = state.settings.preserveArabicHarakat,
                        flushQueue = true,
                    )
                }
            }
        }
    }

    fun stopVoiceTranslation() {
        container.voiceTranslator.stopLiveListening()
        container.ttsEngine.stopSpeaking()
    }

    fun analyzeActiveProjectPitch() {
        val state = uiState.value
        val project = state.activeProject ?: return
        if (isAnalyzingPitch.value) return
        viewModelScope.launch {
            isAnalyzingPitch.value = true
            val voiceLang = if (state.settings.autoTranslateSubtitles) state.settings.translateTargetLang else null
            val summary = container.repository.analyzeProjectPitch(
                projectId = project.id,
                availableVoices = state.ttsState.voices,
                targetVoiceLanguage = voiceLang,
                offlineOnly = state.settings.offlineVoicesOnly,
            )
            statusBanner.value = summary.message
            isAnalyzingPitch.value = false
        }
    }

    fun updateCueText(cue: SubtitleCueEntity, newText: String) {
        viewModelScope.launch {
            container.repository.updateCueText(
                cueId = cue.id,
                newText = newText,
                languageCode = uiState.value.settings.translateTargetLang,
                preserveHarakat = uiState.value.settings.preserveArabicHarakat,
            )
        }
    }

    fun updateSpeaker(speaker: SpeakerProfileEntity) {
        viewModelScope.launch {
            container.repository.updateSpeaker(speaker)
        }
    }

    fun applyTonePreset(speaker: SpeakerProfileEntity, preset: TonePreset) {
        updateSpeaker(
            speaker.copy(
                tonePreset = preset.name,
                pitchMultiplier = preset.pitchBias,
                rateMultiplier = preset.rateBias,
            )
        )
    }

    fun previewSpeaker(speaker: SpeakerProfileEntity, sampleText: String) {
        val state = uiState.value
        val idx = state.activeSpeakers.indexOfFirst { it.id == speaker.id }.coerceAtLeast(0)
        container.ttsEngine.previewSpeaker(
            speaker = speaker,
            sampleText = sampleText,
            offlineOnly = state.settings.offlineVoicesOnly,
            preserveHarakat = state.settings.preserveArabicHarakat,
            speakerIndex = idx,
        )
    }

    fun autoAssignDistinctVoices() {
        val state = uiState.value
        val speakers = state.activeSpeakers
        if (speakers.isEmpty()) return
        val lang = state.activeProject?.languageCode?.ifBlank { state.settings.translateTargetLang }
            ?: state.settings.translateTargetLang
        val updated = com.example.engine.audio.TtsDubEngine.assignDistinctVoicesForced(
            speakers = speakers,
            availableVoices = state.ttsState.voices,
            languageCode = lang,
            offlineOnly = state.settings.offlineVoicesOnly,
        )
        viewModelScope.launch {
            updated.forEach { container.repository.updateSpeaker(it) }
            val distinctCount = updated.mapNotNull { it.voiceName }.distinct().size
            statusBanner.value = if (distinctCount >= speakers.size) {
                "Assigned $distinctCount distinct voices across ${speakers.size} speakers."
            } else {
                "Assigned $distinctCount installed voice(s) for '$lang'. Download more voices in System TTS Settings to make each speaker unique."
            }
        }
    }

    fun previewText(text: String, pitch: Float = 1.0f, rate: Float = 1.0f, voiceName: String? = null, preserveHarakat: Boolean = true) {
        container.ttsEngine.speakDirect(
            text = text,
            speakerLabel = "Audition",
            pitch = pitch,
            rate = rate,
            voiceName = voiceName,
            offlineOnly = uiState.value.settings.offlineVoicesOnly,
            preserveHarakat = preserveHarakat,
            flushQueue = true,
        )
    }

    fun refreshVoices() {
        container.ttsEngine.refreshVoices()
    }

    fun switchTtsEngine(packageName: String) {
        container.ttsEngine.switchEngine(packageName)
        statusBanner.value = "Switching TTS engine…"
    }

    fun downloadLanguagePack(code: String) {
        viewModelScope.launch {
            container.voiceTranslator.downloadLanguagePack(code)
        }
    }

    fun updateSettings(transform: (UserSettings) -> UserSettings) {
        viewModelScope.launch {
            container.preferences.update(transform)
        }
    }

    override fun onCleared() {
        stripJob?.cancel()
        container.videoAudioExtractor.cleanupTempFiles()
        container.voiceTranslator.stopLiveListening()
        container.ttsEngine.stopSpeaking()
        super.onCleared()
    }

    private data class CoreData(
        val projects: List<VideoProjectEntity>,
        val active: VideoProjectEntity?,
        val cues: List<SubtitleCueEntity>,
        val speakers: List<SpeakerProfileEntity>,
        val settings: UserSettings,
    )

    private data class MetaState(
        val mode: PlaybackMode,
        val ocrActive: Boolean,
        val lastOcrText: String,
        val lastOcrTranslatedText: String,
        val isAnalyzingPitch: Boolean,
    )

    private data class EngineSlice(
        val tts: TtsEngineState,
        val translator: TranslatorState,
        val statusBanner: String?,
        val searchQuery: String,
    )

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return VoxDubViewModel(container) as T
        }
    }
}
