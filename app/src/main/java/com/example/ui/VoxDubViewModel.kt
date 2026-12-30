package com.example.ui

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.engine.subtitle.ArabicTextUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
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
    val isScanningVideoOcr: Boolean = false,
    val videoOcrProgress: Float = 0f,
    val videoOcrProgressText: String? = null,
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
    private val isScanningVideoOcr = MutableStateFlow(false)
    private val videoOcrProgress = MutableStateFlow(0f)
    private val videoOcrProgressText = MutableStateFlow<String?>(null)
    private val isAnalyzingPitch = MutableStateFlow(false)
    private val statusBanner = MutableStateFlow<String?>(null)
    private val searchQuery = MutableStateFlow("")
    private var lastPersistedPosMs = -1L
    private var lastPrefetchedAnchorId: Long? = null
    private val inFlightTranslations = mutableSetOf<String>()
    private val liveSubtitleOffsetMs = MutableStateFlow<Int?>(null)
    private var stripJob: Job? = null
    private var fullVideoScanJob: Job? = null
    private var ocrInFlight = false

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
        isScanningVideoOcr,
        videoOcrProgress,
        videoOcrProgressText,
    ) { frames, note, scanning, progress, progressText ->
        OcrMetaState(frames, note, scanning, progress, progressText)
    }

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
            ocrFramesScanned = ocrMeta.framesScanned,
            ocrStatusNote = ocrMeta.statusNote,
            isScanningVideoOcr = ocrMeta.isScanningVideo,
            videoOcrProgress = ocrMeta.videoProgress,
            videoOcrProgressText = ocrMeta.videoProgressText,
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

    fun exportSubtitles(projectId: Long, outputUri: Uri) {
        viewModelScope.launch {
            val state = uiState.value
            val result = container.repository.exportSubtitlesToUri(
                projectId = projectId,
                outputUri = outputUri,
                preserveHarakat = state.settings.preserveArabicHarakat,
            )
            result.onSuccess { count ->
                statusBanner.value = "Downloaded $count subtitle cues as SRT."
            }.onFailure { err ->
                statusBanner.value = err.localizedMessage ?: "Failed to save SRT file."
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
        val activeAtPos = state.activeCues.firstOrNull { syncedPosMs >= it.startMs && syncedPosMs < it.endMs }
        val needsTranslation = state.settings.autoTranslateSubtitles && (
            !state.settings.translateSourceLang.equals(targetLang, ignoreCase = true) ||
                (activeAtPos != null && !activeAtPos.languageCode.equals(targetLang, ignoreCase = true))
            )

        // Proactively pre-translate upcoming cues so voice speaks with ZERO lag when cue arrives
        if (needsTranslation) {
            prefetchUpcomingTranslations(syncedPosMs, state.activeCues, targetLang)
        }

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
        if (ocrInFlight && !forceEmit) return
        ocrInFlight = true
        viewModelScope.launch {
            try {
                val scriptMode = state.settings.ocrScript
                val preferGeminiVision = scriptMode == "ar" ||
                    state.settings.translateSourceLang.equals("ar", ignoreCase = true) ||
                    forceEmit

                if (!preferGeminiVision) {
                    // Fast offline ML Kit pass first for Latin / Japanese captions
                    val mlResult = container.ocrReader.processFrame(
                        frameBitmap = bitmap,
                        cropTopFraction = state.settings.ocrCropTopFraction,
                        cropBottomFraction = state.settings.ocrCropBottomFraction,
                        scriptMode = scriptMode,
                        sourceLangHint = state.settings.translateSourceLang,
                        forceEmit = forceEmit,
                    )
                    if (mlResult != null) {
                        ocrFramesScanned.value = mlResult.framesScanned
                        if (mlResult.text.isNotBlank()) {
                            val passLabel = if (mlResult.usedHighContrastFallback) "high-contrast" else "direct"
                            val scriptTag = if (mlResult.detectedScript == "ja") "JA" else "EN"
                            ocrStatusNote.value = "Frame #${mlResult.framesScanned} • $scriptTag • $passLabel pass"
                            if (mlResult.isNewLine) {
                                handleDetectedOcrText(
                                    sourceText = mlResult.text,
                                    detectedSrc = if (mlResult.detectedScript == "ja") "ja" else state.settings.translateSourceLang,
                                    preTranslated = null,
                                    state = state,
                                )
                            }
                            return@launch
                        }
                    }
                }

                // Multimodal vision pass: reads ANY Arabic font/size/style as well as stylized EN/JA captions
                val frameNum = container.ocrReader.incrementFrameCounter()
                ocrFramesScanned.value = frameNum
                ocrStatusNote.value = "Reading frame #$frameNum (${scriptMode.uppercase()})…"
                val visionResult = container.geminiMediaEngine.readHardcodedSubtitle(
                    frameBitmap = bitmap,
                    cropTopFraction = state.settings.ocrCropTopFraction,
                    cropBottomFraction = state.settings.ocrCropBottomFraction,
                    scriptMode = scriptMode,
                    sourceLang = state.settings.translateSourceLang,
                    targetLang = state.settings.translateTargetLang,
                    autoTranslate = state.settings.autoTranslateSubtitles,
                    preserveHarakat = state.settings.preserveArabicHarakat,
                )

                if (visionResult.sourceText.isBlank()) {
                    ocrStatusNote.value = "No subtitle detected in frame #$frameNum. Adjust crop band around the text."
                    return@launch
                }

                val detectedSrc = when {
                    ArabicTextUtils.containsArabic(visionResult.sourceText) -> "ar"
                    visionResult.detectedScript in listOf("ja", "en", "ar") -> visionResult.detectedScript
                    else -> state.settings.translateSourceLang
                }
                val isNew = container.ocrReader.recordIfNew(visionResult.sourceText, forceEmit)
                ocrStatusNote.value = "Frame #$frameNum • ${detectedSrc.uppercase()} • Vision OCR"
                if (isNew) {
                    handleDetectedOcrText(
                        sourceText = visionResult.sourceText,
                        detectedSrc = detectedSrc,
                        preTranslated = visionResult.translatedText.takeIf { it.isNotBlank() && it != visionResult.sourceText },
                        state = state,
                    )
                }
            } catch (e: TimeoutCancellationException) {
                Log.e("VoxDubViewModel", "Vision OCR timed out", e)
                ocrStatusNote.value = "OCR timed out. Check connection and try Scan Now again."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("VoxDubViewModel", "Vision OCR failed", e)
                ocrStatusNote.value = "OCR error: ${e.localizedMessage ?: "could not analyze frame"}"
            } finally {
                ocrInFlight = false
            }
        }
    }

    private suspend fun handleDetectedOcrText(
        sourceText: String,
        detectedSrc: String,
        preTranslated: String?,
        state: VoxDubUiState,
    ) {
        lastOcrText.value = sourceText
        val targetLang = state.settings.translateTargetLang
        val sameLang = detectedSrc.equals(targetLang, ignoreCase = true)
        if (state.settings.autoTranslateSubtitles && !sameLang) {
            val translated = preTranslated ?: container.voiceTranslator.translateOffline(
                text = sourceText,
                sourceCode = detectedSrc,
                targetCode = targetLang,
            )
            val toSpeak = translated ?: sourceText
            lastOcrTranslatedText.value = translated.orEmpty()
            container.ttsEngine.speakDirect(
                text = toSpeak,
                speakerLabel = "Screen OCR",
                languageCode = if (translated != null) targetLang else detectedSrc,
                offlineOnly = state.settings.offlineVoicesOnly,
                preserveHarakat = state.settings.preserveArabicHarakat,
                flushQueue = true,
            )
        } else {
            lastOcrTranslatedText.value = ""
            container.ttsEngine.speakDirect(
                text = sourceText,
                speakerLabel = "Screen OCR",
                // Explicitly pass detectedSrc so Arabic -> Arabic OCR always selects an Arabic voice
                languageCode = detectedSrc,
                offlineOnly = state.settings.offlineVoicesOnly,
                preserveHarakat = state.settings.preserveArabicHarakat,
                flushQueue = true,
            )
        }
    }

    fun cancelFullVideoScan() {
        fullVideoScanJob?.cancel()
        fullVideoScanJob = null
        isScanningVideoOcr.value = false
        videoOcrProgress.value = 0f
        videoOcrProgressText.value = "Full-video subtitle scan cancelled."
    }

    /**
     * Pre-scans the entire local video across the user's crop band, deduplicates unchanged frames,
     * runs batched Gemini Vision OCR (8 frames per request), merges consecutive readings into clean
     * timed cues, saves them locally in Room, and switches straight to Subtitle Dub for real-time
     * zero-drop Arabic voice playback.
     */
    fun scanWholeVideoSubtitles() {
        val state = uiState.value
        val project = state.activeProject ?: return
        if (project.uriString.isBlank() || isScanningVideoOcr.value) return

        // Stop live frame OCR while batch-scanning the full video
        ocrActive.value = false
        fullVideoScanJob?.cancel()
        fullVideoScanJob = viewModelScope.launch {
            val scriptMode = state.settings.ocrScript
            val srcLang = state.settings.translateSourceLang
            val tgtLang = state.settings.translateTargetLang
            val preserveHarakat = state.settings.preserveArabicHarakat
            val autoTranslate = state.settings.autoTranslateSubtitles
            val sameLang = srcLang.equals(tgtLang, ignoreCase = true)

            isScanningVideoOcr.value = true
            videoOcrProgress.value = 0.02f
            videoOcrProgressText.value = "Preparing video subtitle scan…"
            try {
                val extraction = container.videoSubtitleScanner.extractCandidateFrames(
                    videoUriString = project.uriString,
                    cropTopFraction = state.settings.ocrCropTopFraction,
                    cropBottomFraction = state.settings.ocrCropBottomFraction,
                    onProgress = { pct, msg ->
                        videoOcrProgress.value = pct
                        videoOcrProgressText.value = msg
                    },
                )

                if (extraction.frames.isEmpty()) {
                    videoOcrProgressText.value = extraction.message
                    statusBanner.value = extraction.message
                    return@launch
                }

                val batchSize = 8
                val batches = extraction.frames.chunked(batchSize)
                val rawCues = mutableListOf<com.example.engine.ocr.ScannedRawCue>()
                var lastError: String? = null

                for ((batchIdx, batch) in batches.withIndex()) {
                    val startNum = batch.first().index + 1
                    val endNum = batch.last().index + 1
                    val baseProgress = 0.45f + (batchIdx.toFloat() / batches.size.toFloat()) * 0.50f
                    videoOcrProgress.value = baseProgress
                    videoOcrProgressText.value =
                        "Reading subtitles $startNum–$endNum / ${extraction.frames.size} (${scriptMode.uppercase()})…"

                    try {
                        val batchMap = container.geminiMediaEngine.readHardcodedSubtitleBatch(
                            frames = com.example.engine.ocr.VideoSubtitleScanner.toPayloads(batch),
                            scriptMode = scriptMode,
                            sourceLang = srcLang,
                            targetLang = tgtLang,
                            autoTranslate = autoTranslate,
                            preserveHarakat = preserveHarakat,
                        )
                        for (frame in batch) {
                            val item = batchMap[frame.index] ?: continue
                            val outputText = when {
                                autoTranslate && !sameLang && item.translatedText.isNotBlank() -> item.translatedText
                                else -> item.sourceText
                            }
                            if (outputText.isNotBlank()) {
                                val detectedLang = when {
                                    ArabicTextUtils.containsArabic(outputText) -> "ar"
                                    autoTranslate && !sameLang && item.translatedText.isNotBlank() -> tgtLang
                                    item.detectedScript in listOf("ar", "en", "ja") -> item.detectedScript
                                    else -> ArabicTextUtils.detectLanguageCode(outputText)
                                }
                                rawCues.add(
                                    com.example.engine.ocr.ScannedRawCue(
                                        startMs = frame.startMs,
                                        endMs = frame.endMs,
                                        text = outputText,
                                        languageCode = detectedLang,
                                    )
                                )
                            }
                        }
                    } catch (e: TimeoutCancellationException) {
                        Log.e("VoxDubViewModel", "Subtitle scan batch ${batchIdx + 1} timed out", e)
                        lastError = "Batch timed out. Check connection and retry."
                        if (rawCues.isEmpty() && batchIdx >= 1) break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("VoxDubViewModel", "Subtitle scan batch ${batchIdx + 1} failed", e)
                        lastError = e.localizedMessage ?: "Vision OCR failed."
                        if (rawCues.isEmpty()) break
                    }
                }

                val merged = com.example.engine.ocr.VideoSubtitleScanner.mergeScannedSubtitleCues(
                    rawCues = rawCues,
                    preserveHarakat = preserveHarakat,
                )

                if (merged.isEmpty()) {
                    val failMsg = if (!lastError.isNullOrBlank()) {
                        "Full-video scan failed: $lastError"
                    } else {
                        "Scanned ${extraction.frames.size} frame(s), but no readable subtitles were found inside the crop band."
                    }
                    videoOcrProgressText.value = failMsg
                    statusBanner.value = failMsg
                    return@launch
                }

                videoOcrProgress.value = 0.94f
                videoOcrProgressText.value = "Saving ${merged.size} local subtitle cues…"
                val savedCount = container.repository.saveScannedOcrSubtitles(
                    projectId = project.id,
                    mergedCues = merged,
                    availableVoices = state.ttsState.voices,
                    offlineOnly = state.settings.offlineVoicesOnly,
                )
                videoOcrProgress.value = 0.97f
                videoOcrProgressText.value = "Matching distinct speaker voices from video audio…"
                val pitchSummary = container.repository.analyzeProjectPitch(
                    projectId = project.id,
                    availableVoices = uiState.value.ttsState.voices,
                    targetVoiceLanguage = if (autoTranslate && !sameLang) tgtLang else null,
                    offlineOnly = state.settings.offlineVoicesOnly,
                )
                val partialNote = if (lastError != null) " (stopped early: $lastError)" else ""
                val doneMsg = "Saved $savedCount local cues • ${pitchSummary.message}$partialNote"
                videoOcrProgress.value = 1f
                videoOcrProgressText.value = doneMsg
                statusBanner.value = doneMsg

                // Switch immediately to Subtitle Dub with overlay ON for smooth zero-drop playback
                container.preferences.update { it.copy(showSubtitlesOverlay = true) }
                container.ttsEngine.resetSyncCursor()
                playbackMode.value = PlaybackMode.SUBTITLE_DUB
            } catch (e: CancellationException) {
                throw e
            } finally {
                isScanningVideoOcr.value = false
                fullVideoScanJob = null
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

                val batchSize = 6
                val batches = stripResult.segments.chunked(batchSize)
                var transcribedCount = 0
                var translatedCount = 0
                var lastError: String? = null
                val finalTexts = MutableList(stripResult.segments.size) { "" }

                for ((batchIdx, batch) in batches.withIndex()) {
                    val startNum = batch.first().index + 1
                    val endNum = batch.last().index + 1
                    container.voiceTranslator.updateStripProgress(
                        true,
                        "Transcribing & translating $startNum–$endNum / ${stripResult.segments.size} ($srcLang → $tgtLang)…",
                    )
                    try {
                        val batchMap = container.geminiMediaEngine.transcribeAndTranslateBatch(
                            segments = batch,
                            sourceLang = srcLang,
                            targetLang = tgtLang,
                            preserveHarakat = state.settings.preserveArabicHarakat,
                        )
                        for (seg in batch) {
                            val item = batchMap[seg.index] ?: continue
                            val outputText = if (isSameLanguage) item.sourceText else item.translatedText
                            if (outputText.isNotBlank()) {
                                finalTexts[seg.index] = outputText
                                transcribedCount++
                                if (isSameLanguage || item.translatedText.isNotBlank()) {
                                    translatedCount++
                                }
                            }
                        }
                    } catch (e: TimeoutCancellationException) {
                        Log.e("VoxDubViewModel", "Audio batch ${batchIdx + 1} timed out", e)
                        lastError = "Audio transcription timed out. Check your connection and retry."
                        if (transcribedCount == 0 && batchIdx >= 1) break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("VoxDubViewModel", "Audio batch ${batchIdx + 1} failed", e)
                        lastError = e.localizedMessage ?: "Audio transcription failed."
                        if (transcribedCount == 0) break
                    }
                }

                val speakerCount = stripResult.speakerPitchesHz.size.coerceAtLeast(1)
                if (transcribedCount == 0) {
                    val failMsg = if (!lastError.isNullOrBlank()) {
                        "Could not transcribe audio ($srcLang → $tgtLang): $lastError"
                    } else {
                        "Found ${stripResult.segments.size} audio segments across $speakerCount voice(s), but no spoken words were detected. Check that source language is set correctly ($srcLang)."
                    }
                    container.voiceTranslator.updateStripProgress(
                        isStripping = false,
                        progressText = failMsg,
                        wavPath = null,
                        segmentCount = 0,
                    )
                    statusBanner.value = failMsg
                    return@launch
                }

                // Keep only transcribed segments so the player & Subtitle Dub list have clean playable lines
                val validIndices = finalTexts.indices.filter { finalTexts[it].isNotBlank() }
                val validSegments = validIndices.map { stripResult.segments[it] }
                val validTexts = validIndices.map { finalTexts[it] }

                val savedCount = container.repository.saveStrippedTranscript(
                    projectId = project.id,
                    segments = validSegments,
                    speakerPitchesHz = stripResult.speakerPitchesHz,
                    cueTexts = validTexts,
                    languageCode = if (translatedCount > 0 || isSameLanguage) tgtLang else srcLang,
                    preserveHarakat = state.settings.preserveArabicHarakat,
                    availableVoices = state.ttsState.voices,
                    offlineOnly = state.settings.offlineVoicesOnly,
                )

                val partialNote = if (lastError != null) " (stopped early: $lastError)" else ""
                val summary = if (isSameLanguage) {
                    "Transcribed $savedCount line(s) across $speakerCount voice(s) ($srcLang). Subtitles & voice dub are ready!$partialNote"
                } else {
                    "Translated $savedCount line(s) across $speakerCount voice(s) ($srcLang → $tgtLang). Subtitles & Arabic dub are ready!$partialNote"
                }

                container.voiceTranslator.updateStripProgress(
                    isStripping = false,
                    progressText = summary,
                    wavPath = null,
                    segmentCount = savedCount,
                )
                statusBanner.value = summary
                // Automatically enable subtitle overlay on video and switch to Subtitle Dub so user immediately sees & hears the result!
                container.preferences.update { it.copy(showSubtitlesOverlay = true) }
                container.ttsEngine.resetSyncCursor()
                playbackMode.value = PlaybackMode.SUBTITLE_DUB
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
        fullVideoScanJob?.cancel()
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

    private data class OcrMetaState(
        val framesScanned: Int,
        val statusNote: String?,
        val isScanningVideo: Boolean,
        val videoProgress: Float,
        val videoProgressText: String?,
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
