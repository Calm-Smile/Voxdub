package com.example.ui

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
    private val isAnalyzingPitch = MutableStateFlow(false)
    private val statusBanner = MutableStateFlow<String?>(null)
    private val searchQuery = MutableStateFlow("")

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

    private val coreDataFlow = combine(
        container.repository.projectsFlow,
        activeProjectFlow,
        activeCuesFlow,
        activeSpeakersFlow,
        container.preferences.settingsFlow,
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
        engineFlow,
    ) { core, meta, engine ->
        // Auto-select most recent project for Voices/Player convenience when none selected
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
            statusBanner.value = "Video added. Attach an SRT, VTT, or ASS subtitle file or enable Screen OCR."
            onReady(id)
        }
    }

    fun attachSubtitle(projectId: Long, uri: Uri) {
        viewModelScope.launch {
            val preserve = uiState.value.settings.preserveArabicHarakat
            val result = container.repository.attachSubtitleUri(projectId, uri, preserve)
            result.onSuccess { count ->
                container.ttsEngine.resetSyncCursor()
                statusBanner.value = "Loaded $count timed subtitle cues with speaker voice mapping."
            }.onFailure { err ->
                statusBanner.value = err.localizedMessage ?: "Failed to parse subtitle file."
            }
        }
    }

    fun loadArabicDemoScript(onReady: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val preserve = uiState.value.settings.preserveArabicHarakat
            val id = container.repository.createArabicDemoScript(preserve)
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
        if (!active) container.ocrReader.reset()
    }

    fun onVideoPositionTick(positionMs: Long, isPlaying: Boolean) {
        val state = uiState.value
        val project = state.activeProject ?: return
        if (!isPlaying || state.playbackMode != PlaybackMode.SUBTITLE_DUB) return

        val speakersMap = state.activeSpeakers.associateBy { it.label }
        val cue = container.ttsEngine.onPlaybackTick(
            positionMs = positionMs,
            cues = state.activeCues,
            speakersByLabel = speakersMap,
            preserveHarakat = state.settings.preserveArabicHarakat,
            offlineOnly = state.settings.offlineVoicesOnly,
            fitRateToCue = state.settings.fitSpeechRateToCue,
        )
        // Optional auto-translation of cues when user explicitly enables it
        if (cue != null && state.settings.autoTranslateSubtitles &&
            cue.languageCode != state.settings.translateTargetLang
        ) {
            viewModelScope.launch {
                val translated = container.voiceTranslator.translateOffline(
                    text = cue.text,
                    sourceCode = cue.languageCode,
                    targetCode = state.settings.translateTargetLang,
                )
                if (!translated.isNullOrBlank()) {
                    val sp = speakersMap[cue.speakerLabel]
                    container.ttsEngine.speakDirect(
                        text = translated,
                        speakerLabel = cue.speakerLabel,
                        languageCode = state.settings.translateTargetLang,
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
        // Check id for safe update
        if (project.id > 0L && positionMs % 1500L < 160L) {
            viewModelScope.launch {
                container.repository.updatePlaybackPosition(project.id, positionMs)
            }
        }
    }

    fun persistPosition(projectId: Long, positionMs: Long, durationMs: Long = 0L) {
        viewModelScope.launch {
            container.repository.updatePlaybackPosition(projectId, positionMs)
            if (durationMs > 0L) container.repository.updateDuration(projectId, durationMs)
        }
    }

    fun onSeekPerformed() {
        container.ttsEngine.resetSyncCursor()
    }

    fun onPaused() {
        container.ttsEngine.stopSpeaking()
    }

    fun processOcrBitmap(bitmap: android.graphics.Bitmap) {
        val state = uiState.value
        if (!state.ocrActive || state.playbackMode != PlaybackMode.SCREEN_OCR) return
        viewModelScope.launch {
            val result = container.ocrReader.processFrame(
                frameBitmap = bitmap,
                cropTopFraction = state.settings.ocrCropTopFraction,
                cropBottomFraction = state.settings.ocrCropBottomFraction,
            )
            if (result != null && result.text.isNotBlank() && result.isNewLine) {
                lastOcrText.value = result.text
                if (state.settings.autoTranslateSubtitles) {
                    val translated = container.voiceTranslator.translateOffline(
                        text = result.text,
                        sourceCode = state.settings.translateSourceLang,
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

    fun startVoiceTranslation() {
        val state = uiState.value
        container.voiceTranslator.startLiveListening(
            sourceCode = state.settings.translateSourceLang,
        ) { spokenText, estPitch, estRate ->
            viewModelScope.launch {
                val translated = container.voiceTranslator.translateOffline(
                    text = spokenText,
                    sourceCode = state.settings.translateSourceLang,
                    targetCode = state.settings.translateTargetLang,
                )
                if (!translated.isNullOrBlank()) {
                    container.voiceTranslator.updateLiveTranslated(translated)
                    container.ttsEngine.speakDirect(
                        text = translated,
                        speakerLabel = "Live Dub",
                        languageCode = state.settings.translateTargetLang,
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
        val project = uiState.value.activeProject ?: return
        if (isAnalyzingPitch.value) return
        viewModelScope.launch {
            isAnalyzingPitch.value = true
            val summary = container.repository.analyzeProjectPitch(project.id)
            statusBanner.value = summary.message
            isAnalyzingPitch.value = false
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
        val settings = uiState.value.settings
        container.ttsEngine.previewSpeaker(
            speaker = speaker,
            sampleText = sampleText,
            offlineOnly = settings.offlineVoicesOnly,
            preserveHarakat = settings.preserveArabicHarakat,
        )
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
