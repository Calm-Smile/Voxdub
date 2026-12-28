package com.example.engine.translate

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class SttSegmentResult(
    val text: String?,
    val errorCode: Int? = null,
    val errorMessage: String? = null,
)

data class TranslationLanguage(
    val code: String,
    val name: String,
    val nativeName: String,
)

data class TranslatorState(
    val isListening: Boolean = false,
    val isStrippingAudio: Boolean = false,
    val stripProgressText: String? = null,
    val strippedWavPath: String? = null,
    val strippedSegmentCount: Int = 0,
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
    TranslationLanguage("ja", "Japanese", "日本語"),
    TranslationLanguage("es", "Spanish", "Español"),
    TranslationLanguage("fr", "French", "Français"),
    TranslationLanguage("de", "German", "Deutsch"),
    TranslationLanguage("tr", "Turkish", "Türkçe"),
    TranslationLanguage("ur", "Urdu", "اردو"),
    TranslationLanguage("hi", "Hindi", "हिन्दी"),
    TranslationLanguage("ru", "Russian", "Русский"),
    TranslationLanguage("ko", "Korean", "한국어"),
    TranslationLanguage("zh", "Chinese", "中文"),
)

/**
 * Offline voice translation engine:
 * 1) Android 13+ direct PCM file transcription (EXTRA_AUDIO_SOURCE) on stripped video audio segments.
 * 2) Live microphone listening mode with proper retry backoff & real error diagnostics (no silent loops).
 * 3) ML Kit On-Device Translation packs cached locally for 100% offline translation.
 */
class OfflineVoiceTranslator(private val context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }
    private var speechRecognizer: SpeechRecognizer? = null
    private var activeTranslator: Translator? = null
    private var activePair: Pair<String, String>? = null
    private val verifiedPairs = mutableSetOf<Pair<String, String>>()
    private val translationCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var keepListening = false
    private var consecutiveErrors = 0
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
                statusMessage = "Pack download failed: ${t.localizedMessage ?: "connect once to cache pack offline"}",
            )
            false
        }
    }

    fun getCachedTranslation(text: String, sourceCode: String, targetCode: String): String? {
        if (text.isBlank()) return null
        if (sourceCode.equals(targetCode, ignoreCase = true)) return text
        return translationCache[cacheKey(sourceCode, targetCode, text)]
    }

    fun clearTranslationCache() {
        translationCache.clear()
    }

    private fun cacheKey(src: String, tgt: String, text: String): String = "$src->$tgt|$text"

    suspend fun translateOffline(
        text: String,
        sourceCode: String,
        targetCode: String,
    ): String? {
        if (text.isBlank()) return null
        if (sourceCode.equals(targetCode, ignoreCase = true)) return text

        val key = cacheKey(sourceCode, targetCode, text)
        translationCache[key]?.let { return it }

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
            // Only verify/download the model once per language pair so subsequent cues translate in milliseconds
            if (pair !in verifiedPairs) {
                translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitTask()
                verifiedPairs.add(pair)
                refreshDownloadedModels()
            }
            val translated = translator.translate(text).awaitTask()
            if (translated.isNotBlank()) {
                translationCache[key] = translated
            }
            translated
        } catch (t: Throwable) {
            verifiedPairs.remove(pair)
            _state.value = _state.value.copy(
                statusMessage = "Download ${languageDisplayName(sourceCode)} & ${languageDisplayName(targetCode)} packs in Settings for offline translation.",
            )
            null
        }
    }

    /**
     * Direct stripped-audio transcription using Android 13+ (API 33+) SpeechRecognizer.EXTRA_AUDIO_SOURCE.
     * Tries the on-device recognizer first, falls back once to the standard recognizer with
     * EXTRA_PREFER_OFFLINE, retries on BUSY/TOO_MANY_REQUESTS, and reports exact error diagnostics.
     */
    suspend fun transcribeStrippedPcmSegmentDetailed(
        pcm16kFile: File,
        sourceCode: String,
    ): SttSegmentResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return SttSegmentResult(null, -1, "Direct audio file transcription requires Android 13 or newer.")
        }
        if (!pcm16kFile.exists() || pcm16kFile.length() < 1600L) {
            return SttSegmentResult(null, null, null)
        }
        val onDeviceOk = runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }.getOrDefault(false)
        val standardOk = runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)
        if (!onDeviceOk && !standardOk) {
            return SttSegmentResult(null, -2, "No Speech Recognition service is installed on this device.")
        }

        val firstTry = runSinglePcmRecognition(pcm16kFile, sourceCode, preferOnDeviceClass = onDeviceOk)
        if (!firstTry.text.isNullOrBlank()) return firstTry

        // Retry once with short backoff if recognizer was briefly busy / rate-limited
        if (firstTry.errorCode == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
            firstTry.errorCode == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS
        ) {
            delay(500L)
            val retry = runSinglePcmRecognition(pcm16kFile, sourceCode, preferOnDeviceClass = onDeviceOk)
            if (!retry.text.isNullOrBlank()) return retry
        }

        // If on-device recognizer missed language pack / disconnected, try standard service once
        if (onDeviceOk && standardOk && (
                firstTry.errorCode == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                    firstTry.errorCode == SpeechRecognizer.ERROR_SERVER_DISCONNECTED ||
                    firstTry.errorCode == SpeechRecognizer.ERROR_CLIENT
                )
        ) {
            delay(180L)
            val fallback = runSinglePcmRecognition(pcm16kFile, sourceCode, preferOnDeviceClass = false)
            if (!fallback.text.isNullOrBlank()) return fallback
            return fallback
        }
        return firstTry
    }

    suspend fun transcribeStrippedPcmSegment(
        pcm16kFile: File,
        sourceCode: String,
    ): String? = transcribeStrippedPcmSegmentDetailed(pcm16kFile, sourceCode).text

    private suspend fun runSinglePcmRecognition(
        pcm16kFile: File,
        sourceCode: String,
        preferOnDeviceClass: Boolean,
    ): SttSegmentResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return SttSegmentResult(null, -1, "Requires Android 13+.")
        }
        val result = withTimeoutOrNull(14_000L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val pfd = runCatching {
                        ParcelFileDescriptor.open(pcm16kFile, ParcelFileDescriptor.MODE_READ_ONLY)
                    }.getOrNull()
                    if (pfd == null) {
                        cont.resume(SttSegmentResult(null, -3, "Could not open audio segment file."))
                        return@suspendCancellableCoroutine
                    }

                    val recognizer = runCatching {
                        if (preferOnDeviceClass) {
                            SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                        } else {
                            SpeechRecognizer.createSpeechRecognizer(appContext)
                        }
                    }.getOrNull()
                    if (recognizer == null) {
                        runCatching { pfd.close() }
                        cont.resume(SttSegmentResult(null, -4, "Could not create SpeechRecognizer instance."))
                        return@suspendCancellableCoroutine
                    }

                    var finished = false
                    fun finish(res: SttSegmentResult) {
                        if (finished) return
                        finished = true
                        runCatching { recognizer.destroy() }
                        runCatching { pfd.close() }
                        if (cont.isActive) cont.resume(res)
                    }

                    recognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) = Unit
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() = Unit
                        override fun onError(error: Int) {
                            finish(SttSegmentResult(null, error, errorName(error)))
                        }
                        override fun onResults(results: Bundle?) {
                            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                            finish(SttSegmentResult(text?.takeIf { it.isNotBlank() }, null, null))
                        }
                        override fun onPartialResults(partialResults: Bundle?) = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })

                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTagFor(sourceCode))
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOnDeviceClass)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pfd)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
                    }
                    cont.invokeOnCancellation {
                        finished = true
                        runCatching { recognizer.destroy() }
                        runCatching { pfd.close() }
                    }
                    runCatching { recognizer.startListening(intent) }.onFailure {
                        finish(SttSegmentResult(null, -5, it.localizedMessage ?: "startListening failed"))
                    }
                }
            }
        }
        return result ?: SttSegmentResult(null, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, "Speech recognition timed out")
    }

    fun supportsDirectFileTranscription(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }.getOrDefault(false) ||
                runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)
            )
    }

    fun updateStripProgress(isStripping: Boolean, progressText: String? = null, wavPath: String? = null, segmentCount: Int? = null) {
        _state.value = _state.value.copy(
            isStrippingAudio = isStripping,
            stripProgressText = progressText,
            strippedWavPath = wavPath ?: _state.value.strippedWavPath,
            strippedSegmentCount = segmentCount ?: _state.value.strippedSegmentCount,
            statusMessage = progressText ?: _state.value.statusMessage,
        )
    }

    fun startLiveListening(
        sourceCode: String,
        onFinalUtterance: (text: String, estimatedPitch: Float, estimatedRate: Float) -> Unit,
    ) {
        if (!runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)) {
            _state.value = _state.value.copy(
                speechAvailable = false,
                isListening = false,
                statusMessage = "Speech recognition service unavailable. Use 'Strip & Analyze Video Audio' instead.",
            )
            return
        }
        keepListening = true
        consecutiveErrors = 0
        _state.value = _state.value.copy(
            isListening = true,
            statusMessage = "Listening (${languageDisplayName(sourceCode)})… speak clearly or play video aloud.",
        )
        mainHandler.post { launchRecognizerSession(sourceCode, onFinalUtterance) }
    }

    private fun launchRecognizerSession(
        sourceCode: String,
        onFinalUtterance: (text: String, estimatedPitch: Float, estimatedRate: Float) -> Unit,
    ) {
        if (!keepListening) return
        runCatching { speechRecognizer?.destroy() }
        val recognizer = runCatching { SpeechRecognizer.createSpeechRecognizer(appContext) }.getOrNull()
        if (recognizer == null) {
            stopLiveListening("Could not initialize speech recognizer on this device.")
            return
        }
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                rmsSamples.clear()
                utteranceStartMs = System.currentTimeMillis()
                consecutiveErrors = 0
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
                if (!keepListening) return
                // Fatal errors: stop cleanly and explain why instead of infinite silent loop!
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        stopLiveListening("Microphone permission denied.")
                        return
                    }
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                        stopLiveListening("Offline speech pack for ${languageDisplayName(sourceCode)} is not installed. Download it in Android Speech Settings.")
                        return
                    }
                    SpeechRecognizer.ERROR_CLIENT,
                    SpeechRecognizer.ERROR_AUDIO -> {
                        stopLiveListening("Audio input error (${errorName(error)}). Close other mic apps or try Strip Video Audio.")
                        return
                    }
                }
                consecutiveErrors++
                if (consecutiveErrors >= 5) {
                    stopLiveListening("Stopped listening after repeated errors: ${errorName(error)}.")
                    return
                }
                val delayMs = if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    500L
                } else {
                    1_200L * consecutiveErrors
                }
                _state.value = _state.value.copy(statusMessage = "${errorName(error)} — retrying…")
                mainHandler.postDelayed({ launchRecognizerSession(sourceCode, onFinalUtterance) }, delayMs)
            }

            override fun onResults(results: Bundle?) {
                consecutiveErrors = 0
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                if (spoken.isNotBlank()) {
                    val elapsedSec = ((System.currentTimeMillis() - utteranceStartMs).coerceAtLeast(500L)) / 1000f
                    val charsPerSec = spoken.length / elapsedSec
                    val avgRms = if (rmsSamples.isNotEmpty()) rmsSamples.average().toFloat() else 4f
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
                    mainHandler.postDelayed({ launchRecognizerSession(sourceCode, onFinalUtterance) }, 350L)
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

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTagFor(sourceCode))
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        runCatching { recognizer.startListening(intent) }.onFailure {
            stopLiveListening("Could not start microphone listener: ${it.localizedMessage}")
        }
    }

    fun updateLiveTranslated(text: String) {
        _state.value = _state.value.copy(liveTranslatedText = text)
    }

    fun stopLiveListening(message: String? = null) {
        keepListening = false
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.post {
            runCatching { speechRecognizer?.stopListening() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
        _state.value = _state.value.copy(
            isListening = false,
            liveRmsDb = 0f,
            statusMessage = message,
        )
    }

    fun close() {
        stopLiveListening()
        runCatching { activeTranslator?.close() }
        activeTranslator = null
    }

    fun languageDisplayName(code: String): String {
        return SUPPORTED_TRANSLATION_LANGUAGES.firstOrNull { it.code.equals(code, true) }?.name ?: code.uppercase()
    }

    private fun localeTagFor(code: String): String = when (code) {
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
        else -> code
    }

    private fun errorName(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
        SpeechRecognizer.ERROR_CLIENT -> "Client error"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mic permission required"
        SpeechRecognizer.ERROR_NETWORK -> "Network error"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech heard"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy"
        SpeechRecognizer.ERROR_SERVER -> "Speech engine error"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Language not supported"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Offline speech pack missing"
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "Too many requests (rate limited)"
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Speech service disconnected"
        SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> "Speech service cannot check language support"
        else -> "Error $code"
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result -> cont.resume(result) }
        addOnFailureListener { e -> cont.resumeWithException(e) }
        addOnCanceledListener { cont.cancel() }
    }
}
