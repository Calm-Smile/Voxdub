package com.example.engine.translate

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class TranslationLanguage(
    val code: String,
    val name: String,
    val nativeName: String,
)

data class TranslatorState(
    val isListening: Boolean = false,
    val liveSourceText: String = "",
    val liveTranslatedText: String = "",
    val estimatedPitchMultiplier: Float = 1.0f,
    val estimatedRateMultiplier: Float = 1.0f,
    val liveRmsDb: Float = 0f,
    val downloadedLanguages: Set<String> = emptySet(),
    val downloadingLanguages: Set<String> = emptySet(),
    val statusMessage: String? = null,
    val speechAvailable: Boolean = true,
)

val SUPPORTED_TRANSLATION_LANGUAGES = listOf(
    TranslationLanguage("ar", "Arabic", "العربية"),
    TranslationLanguage("en", "English", "English"),
    TranslationLanguage("es", "Spanish", "Español"),
    TranslationLanguage("fr", "French", "Français"),
    TranslationLanguage("de", "German", "Deutsch"),
    TranslationLanguage("tr", "Turkish", "Türkçe"),
    TranslationLanguage("ur", "Urdu", "اردو"),
    TranslationLanguage("hi", "Hindi", "हिन्दी"),
    TranslationLanguage("ru", "Russian", "Русский"),
    TranslationLanguage("ja", "Japanese", "日本語"),
    TranslationLanguage("ko", "Korean", "한국어"),
    TranslationLanguage("zh", "Chinese", "中文"),
)

/**
 * Fully offline-capable voice translation engine combining Android SpeechRecognizer
 * (preferring offline packs, measuring live vocal RMS energy/cadence to match speaker tone)
 * with ML Kit On-Device Translation packs.
 */
class OfflineVoiceTranslator(private val context: Context) {
    private val appContext = context.applicationContext
    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }
    private var speechRecognizer: SpeechRecognizer? = null
    private var activeTranslator: Translator? = null
    private var activePair: Pair<String, String>? = null
    private var keepListening = false
    private val rmsSamples = ArrayDeque<Float>()
    private var utteranceStartMs = 0L

    private val _state = MutableStateFlow(
        TranslatorState(
            speechAvailable = runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)
        )
    )
    val state: StateFlow<TranslatorState> = _state.asStateFlow()

    suspend fun refreshDownloadedModels() {
        runCatching {
            val models = modelManager.getDownloadedModels(TranslateRemoteModel::class.java).awaitTask()
            val codes = models.map { it.language }.toSet()
            _state.value = _state.value.copy(downloadedLanguages = codes)
        }
    }

    suspend fun downloadLanguagePack(code: String): Boolean {
        val mlCode = TranslateLanguage.fromLanguageTag(code) ?: return false
        _state.value = _state.value.copy(
            downloadingLanguages = _state.value.downloadingLanguages + mlCode,
            statusMessage = "Downloading offline pack for ${languageDisplayName(code)}…",
        )
        return try {
            val model = TranslateRemoteModel.Builder(mlCode).build()
            val conditions = DownloadConditions.Builder().build()
            modelManager.download(model, conditions).awaitTask()
            refreshDownloadedModels()
            _state.value = _state.value.copy(
                downloadingLanguages = _state.value.downloadingLanguages - mlCode,
                statusMessage = "${languageDisplayName(code)} pack ready offline.",
            )
            true
        } catch (t: Throwable) {
            _state.value = _state.value.copy(
                downloadingLanguages = _state.value.downloadingLanguages - mlCode,
                statusMessage = "Pack download failed: ${t.localizedMessage ?: "check connection once to cache offline"}",
            )
            false
        }
    }

    suspend fun translateOffline(
        text: String,
        sourceCode: String,
        targetCode: String,
    ): String? {
        if (text.isBlank()) return null
        if (sourceCode.equals(targetCode, ignoreCase = true)) return text

        val src = TranslateLanguage.fromLanguageTag(sourceCode) ?: return null
        val tgt = TranslateLanguage.fromLanguageTag(targetCode) ?: return null

        val pair = src to tgt
        val translator = if (activePair == pair && activeTranslator != null) {
            activeTranslator!!
        } else {
            runCatching { activeTranslator?.close() }
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(src)
                .setTargetLanguage(tgt)
                .build()
            val created = Translation.getClient(options)
            activeTranslator = created
            activePair = pair
            created
        }

        return try {
            // Will succeed instantly offline when models are already downloaded.
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitTask()
            refreshDownloadedModels()
            translator.translate(text).awaitTask()
        } catch (t: Throwable) {
            _state.value = _state.value.copy(
                statusMessage = "Download ${languageDisplayName(sourceCode)} & ${languageDisplayName(targetCode)} packs in Settings for offline translation.",
            )
            null
        }
    }

    fun startLiveListening(
        sourceCode: String,
        onFinalUtterance: (text: String, estimatedPitch: Float, estimatedRate: Float) -> Unit,
    ) {
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            _state.value = _state.value.copy(
                speechAvailable = false,
                isListening = false,
                statusMessage = "On-device speech recognition is unavailable on this device.",
            )
            return
        }
        keepListening = true
        _state.value = _state.value.copy(
            isListening = true,
            statusMessage = "Listening (${languageDisplayName(sourceCode)}, offline preferred)…",
        )
        launchRecognizerSession(sourceCode, onFinalUtterance)
    }

    private fun launchRecognizerSession(
        sourceCode: String,
        onFinalUtterance: (text: String, estimatedPitch: Float, estimatedRate: Float) -> Unit,
    ) {
        runCatching { speechRecognizer?.destroy() }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                rmsSamples.clear()
                utteranceStartMs = System.currentTimeMillis()
            }

            override fun onBeginningOfSpeech() {
                utteranceStartMs = System.currentTimeMillis()
            }

            override fun onRmsChanged(rmsdB: Float) {
                rmsSamples.addLast(rmsdB)
                if (rmsSamples.size > 40) rmsSamples.removeFirst()
                _state.value = _state.value.copy(liveRmsDb = rmsdB.coerceIn(-2f, 12f))
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                if (keepListening && error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    _state.value = _state.value.copy(
                        statusMessage = if (error == SpeechRecognizer.ERROR_NO_MATCH) "Waiting for speech…" else "Re-listening…",
                    )
                    launchRecognizerSession(sourceCode, onFinalUtterance)
                } else {
                    stopLiveListening()
                }
            }

            override fun onResults(results: Bundle?) {
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                if (spoken.isNotBlank()) {
                    val elapsedSec = ((System.currentTimeMillis() - utteranceStartMs).coerceAtLeast(500L)) / 1000f
                    val charsPerSec = spoken.length / elapsedSec
                    val avgRms = if (rmsSamples.isNotEmpty()) rmsSamples.average().toFloat() else 4f
                    // Map vocal loudness and speaking cadence into a responsive tone-matched TTS estimate
                    val estPitch = when {
                        avgRms > 7.5f -> 1.12f
                        avgRms < 2.2f -> 0.86f
                        else -> 1.00f
                    }
                    val estRate = (charsPerSec / 13.5f).coerceIn(0.84f, 1.24f)
                    _state.value = _state.value.copy(
                        liveSourceText = spoken,
                        estimatedPitchMultiplier = estPitch,
                        estimatedRateMultiplier = estRate,
                    )
                    onFinalUtterance(spoken, estPitch, estRate)
                }
                if (keepListening) {
                    launchRecognizerSession(sourceCode, onFinalUtterance)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (partial.isNotBlank()) {
                    _state.value = _state.value.copy(liveSourceText = partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val localeTag = when (sourceCode) {
            "ar" -> "ar-SA"
            "en" -> "en-US"
            "es" -> "es-ES"
            "fr" -> "fr-FR"
            "de" -> "de-DE"
            "tr" -> "tr-TR"
            "ur" -> "ur-PK"
            "hi" -> "hi-IN"
            "ru" -> "ru-RU"
            "ja" -> "ja-JP"
            "ko" -> "ko-KR"
            "zh" -> "zh-CN"
            else -> sourceCode
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        runCatching { recognizer.startListening(intent) }
    }

    fun updateLiveTranslated(text: String) {
        _state.value = _state.value.copy(liveTranslatedText = text)
    }

    fun stopLiveListening() {
        keepListening = false
        runCatching { speechRecognizer?.stopListening() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        _state.value = _state.value.copy(isListening = false, liveRmsDb = 0f, statusMessage = null)
    }

    fun close() {
        stopLiveListening()
        runCatching { activeTranslator?.close() }
        activeTranslator = null
    }

    fun languageDisplayName(code: String): String {
        return SUPPORTED_TRANSLATION_LANGUAGES.firstOrNull { it.code.equals(code, true) }?.name ?: code.uppercase()
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result -> cont.resume(result) }
        addOnFailureListener { e -> cont.resumeWithException(e) }
        addOnCanceledListener { cont.cancel() }
    }
}
