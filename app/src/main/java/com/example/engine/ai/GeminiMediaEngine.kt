package com.example.engine.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.ensureFirebaseInitialized
import com.example.engine.audio.StrippedSpeechSegment
import com.example.engine.subtitle.ArabicTextUtils
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

private const val TAG = "GeminiMediaEngine"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class GeminiOcrResult(
    val sourceText: String,
    val translatedText: String,
    val detectedScript: String,
)

data class ScannedFramePayload(
    val index: Int,
    val jpegBytes: ByteArray,
)

data class GeminiOcrBatchItem(
    val index: Int,
    val sourceText: String,
    val translatedText: String,
    val detectedScript: String,
)

data class GeminiTranscriptItem(
    val index: Int,
    val sourceText: String,
    val translatedText: String,
)

/**
 * Firebase AI Logic multimodal engine for VoxDub:
 * 1) Reads hardcoded video subtitles in ANY font/style/size — including stylized Arabic calligraphy,
 *    Japanese anime captions, and English text — directly from cropped video frame bitmaps.
 * 2) Batches stripped 16 kHz PCM speech segments (wrapped as compact WAV audio) to accurately
 *    transcribe and translate Japanese, English, or Arabic dialogue into natural target-language
 *    subtitles (e.g., Japanese episode → Arabic subtitles & voice) without relying on Android's
 *    offline SpeechRecognizer packs.
 */
class GeminiMediaEngine(context: Context) {
    private val appContext = context.applicationContext

    private fun requireFirebaseReady() {
        if (!ensureFirebaseInitialized(appContext)) {
            throw IllegalStateException(
                "Firebase is not configured in this APK (app/google-services.json was missing during build). " +
                    "Sync/push app/google-services.json from AI Studio to GitHub and rebuild the APK."
            )
        }
    }

    private val ocrSchema = Schema.obj(
        properties = mapOf(
            "sourceText" to Schema.string(
                description = "Exact subtitle text visible in the image, or empty string if no subtitle is present."
            ),
            "translatedText" to Schema.string(
                description = "Natural translation into the target language, or same as sourceText when source matches target, or empty string if no subtitle."
            ),
            "detectedLanguage" to Schema.enumeration(
                values = listOf("ar", "en", "ja", "other", "none"),
                description = "Detected language code of the visible subtitle."
            ),
        )
    )

    private val transcriptBatchSchema = Schema.obj(
        properties = mapOf(
            "items" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "index" to Schema.integer(description = "Exact segment index number provided in the label."),
                        "sourceText" to Schema.string(description = "Transcribed spoken dialogue in the source language, or empty string if only music/noise/SFX."),
                        "translatedText" to Schema.string(description = "Natural subtitle translation into the target language, or same as sourceText if same language, or empty string if no speech."),
                    )
                ),
                description = "One entry per audio segment in the batch."
            )
        )
    )

    private val ocrBatchSchema = Schema.obj(
        properties = mapOf(
            "items" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "index" to Schema.integer(description = "Exact Frame index integer provided before the image."),
                        "sourceText" to Schema.string(description = "Exact hardcoded subtitle text visible in the image, or empty string if no subtitle."),
                        "translatedText" to Schema.string(description = "Natural translation into target language, or same as sourceText if same language, or empty string if no subtitle."),
                        "detectedLanguage" to Schema.enumeration(
                            values = listOf("ar", "en", "ja", "other", "none"),
                            description = "Detected language code of the visible subtitle."
                        ),
                    )
                ),
                description = "One entry per frame image in the batch."
            )
        )
    )

    private fun ocrConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = ocrSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun ocrBatchConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = ocrBatchSchema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun transcriptConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = transcriptBatchSchema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val firebaseAi by lazy {
        Firebase.ai(
            backend = GenerativeBackend.googleAI(),
            useLimitedUseAppCheckTokens = true,
        )
    }

    private val primaryOcrModel by lazy {
        firebaseAi.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = ocrConfig(ThinkingLevel.LOW),
        )
    }

    private val fallbackOcrModel by lazy {
        firebaseAi.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = ocrConfig(ThinkingLevel.MINIMAL),
        )
    }

    private val primaryOcrBatchModel by lazy {
        firebaseAi.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = ocrBatchConfig(ThinkingLevel.LOW),
        )
    }

    private val fallbackOcrBatchModel by lazy {
        firebaseAi.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = ocrBatchConfig(ThinkingLevel.MINIMAL),
        )
    }

    private val primaryAudioModel by lazy {
        firebaseAi.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = transcriptConfig(ThinkingLevel.LOW),
        )
    }

    private val fallbackAudioModel by lazy {
        firebaseAi.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = transcriptConfig(ThinkingLevel.MINIMAL),
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private fun inspectAppCheckToken(rawToken: String, expireTimeMillis: Long): String {
        if (rawToken.isBlank()) return "empty token"
        val nowSec = System.currentTimeMillis() / 1000L
        val parts = rawToken.split('.')
        return try {
            if (parts.size == 3) {
                val payloadBytes = android.util.Base64.decode(
                    parts[1],
                    android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                )
                val payload = JSONObject(String(payloadBytes, Charsets.UTF_8))
                val err = payload.optString("error", "")
                if (err.isNotBlank()) {
                    "dummy-error=$err"
                } else {
                    val sub = payload.optString("sub", "?")
                    val iat = payload.optLong("iat", -1L)
                    val exp = payload.optLong("exp", -1L)
                    val iatAge = if (iat > 0L) "${nowSec - iat}s ago" else "?"
                    val expIn = if (exp > 0L) "${exp - nowSec}s" else "?"
                    val ttlMs = if (expireTimeMillis > 0L) "${(expireTimeMillis - System.currentTimeMillis()) / 1000L}s" else "?"
                    "jwt(sub=$sub, iat=$iatAge, expIn=$expIn, sdkTtl=$ttlMs)"
                }
            } else {
                val decoded = runCatching {
                    String(
                        android.util.Base64.decode(
                            rawToken,
                            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                        ),
                        Charsets.UTF_8
                    )
                }.getOrDefault("")
                if (decoded.contains("error", ignoreCase = true)) {
                    "dummy($decoded)"
                } else {
                    "non-jwt(parts=${parts.size}, len=${rawToken.length})"
                }
            }
        } catch (e: Exception) {
            "unparseable(parts=${parts.size}, len=${rawToken.length}: ${e.javaClass.simpleName})"
        }
    }

    private fun formatFriendlyAiError(e: Exception, tokenRefreshNote: String? = null): Exception {
        val raw = e.message.orEmpty()
        val causeMsg = e.cause?.message?.takeIf { it.isNotBlank() && it != raw }
        val rawWithMeta = buildString {
            append(e.javaClass.simpleName)
            append(": ")
            append(raw)
            if (causeMsg != null) {
                append(" | cause=")
                append(causeMsg)
            }
        }
        if (raw.contains("app check", ignoreCase = true) || !tokenRefreshNote.isNullOrBlank()) {
            val mode = com.example.AppCheckDiagnostics.activeMode
            val token = com.example.AppCheckDiagnostics.activeDebugToken
            val opts = runCatching { com.google.firebase.FirebaseApp.getInstance().options }.getOrNull()
            val proj = opts?.projectId ?: "unknown"
            val appId = opts?.applicationId ?: "unknown"
            val refreshPart = if (!tokenRefreshNote.isNullOrBlank()) " | Token refresh: $tokenRefreshNote" else ""
            val detail = when {
                !token.isNullOrBlank() && mode != "debug-intent" ->
                    "App Check ($mode) rejected [$proj / $appId]. Token: '$token'. " +
                        "Check device clock (auto date/time), Firebase Console → App Check → com.aistudio.voxdub.qvtkma → Manage debug tokens, then force-stop and reopen. ($rawWithMeta$refreshPart)"
                mode == "recaptcha" ->
                    "App Check (reCAPTCHA) rejected [$proj / $appId]. Verify SHA-1/SHA-256 or register a debug token. ($rawWithMeta$refreshPart)"
                else ->
                    "App Check ($mode) rejected [$proj / $appId]. ($rawWithMeta$refreshPart)"
            }
            return IllegalStateException(detail, e)
        }
        return e
    }

    private data class RefreshCheck(val ok: Boolean, val summary: String)

    private suspend fun tryForceRefreshAppCheckToken(): Result<RefreshCheck> = runCatching {
        val appCheck = com.google.firebase.appcheck.FirebaseAppCheck.getInstance()
        val task = appCheck.limitedUseAppCheckToken
        kotlinx.coroutines.suspendCancellableCoroutine<RefreshCheck> { cont ->
            task.addOnSuccessListener { result ->
                val raw = result.token
                val info = inspectAppCheckToken(raw, result.expireTimeMillis)
                val isValidJwt = raw.split('.').size == 3 && !info.startsWith("dummy")
                cont.resumeWith(Result.success(RefreshCheck(ok = isValidJwt, summary = info)))
            }
            task.addOnFailureListener { err ->
                cont.resumeWith(Result.failure(err))
            }
            task.addOnCanceledListener {
                cont.cancel()
            }
        }
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e.message.orEmpty().contains("app check", ignoreCase = true)) {
                val refresh = tryForceRefreshAppCheckToken()
                val check = refresh.getOrNull()
                if (check != null && check.ok) {
                    Log.i(TAG, "App Check token force-refreshed (${check.summary}); retrying request once.")
                    return try {
                        withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
                    } catch (retryErr: CancellationException) {
                        throw retryErr
                    } catch (retryErr: Exception) {
                        throw formatFriendlyAiError(retryErr, "ok ${check.summary} but API still rejected")
                    }
                } else {
                    val note = check?.summary
                        ?: refresh.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.localizedMessage}" }
                        ?: "returned empty token"
                    throw formatFriendlyAiError(e, note)
                }
            }
            if (!isTransientAiFailure(e)) {
                throw formatFriendlyAiError(e)
            }
            Log.w(TAG, "Primary model hit transient error; failing over", e)
        }
        return try {
            withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw formatFriendlyAiError(e)
        }
    }

    /**
     * Reads hardcoded subtitles from a video frame crop using Gemini Vision.
     * Excels at small, colorful, outlined, or stylized Arabic fonts that on-device ML Kit cannot read.
     */
    suspend fun readHardcodedSubtitle(
        frameBitmap: Bitmap,
        cropTopFraction: Float,
        cropBottomFraction: Float,
        scriptMode: String,
        sourceLang: String,
        targetLang: String,
        autoTranslate: Boolean,
        preserveHarakat: Boolean,
    ): GeminiOcrResult = withContext(Dispatchers.Default) {
        requireFirebaseReady()
        val h = frameBitmap.height
        val w = frameBitmap.width
        require(w >= 32 && h >= 32) { "Video frame is too small for subtitle recognition." }

        val safeTop = cropTopFraction.coerceIn(0.05f, 0.90f)
        val safeBottom = cropBottomFraction.coerceIn(safeTop + 0.08f, 1.0f)
        val topPx = (h * safeTop).toInt().coerceIn(0, h - 16)
        val bottomPx = (h * safeBottom).toInt().coerceIn(topPx + 16, h)
        val cropHeight = (bottomPx - topPx).coerceAtLeast(16)

        val cropped = Bitmap.createBitmap(frameBitmap, 0, topPx, w, cropHeight)
        // Scale tiny subtitle bands up cleanly so thin Arabic dots/harakat are crisp, while capping max width
        val scaled = try {
            val scale = when {
                cropHeight < 180 -> (260f / cropHeight).coerceIn(1.5f, 2.8f)
                w > 1280 -> 1280f / w.toFloat()
                else -> 1f
            }
            if (kotlin.math.abs(scale - 1f) > 0.08f) {
                Bitmap.createScaledBitmap(
                    cropped,
                    (w * scale).roundToInt().coerceAtLeast(64),
                    (cropHeight * scale).roundToInt().coerceAtLeast(32),
                    true,
                )
            } else cropped
        } finally {
            // cropped may be returned directly when scale ~= 1f
        }

        val scriptHint = when (scriptMode) {
            "ar" -> "Focus on Arabic (العربية) hardcoded subtitle text, even if small, stylized, or outlined."
            "ja" -> "Focus on Japanese (日本語) hardcoded subtitle text."
            "en" -> "Focus on English/Latin hardcoded subtitle text."
            else -> "Detect the subtitle language automatically (Arabic, Japanese, English, or other)."
        }
        val harakatRule = if (preserveHarakat && targetLang.equals("ar", ignoreCase = true)) {
            "Include clear Arabic diacritics (harakat/tashkeel) lightly only when helpful for natural pronunciation, otherwise write clean standard Arabic."
        } else {
            "Write clean Arabic without extra diacritics."
        }
        val translateRule = if (autoTranslate) {
            "If the detected subtitle language differs from '$targetLang' (and is not empty), translate it naturally into '$targetLang' in translatedText. If it is already in '$targetLang' (for example Arabic → Arabic), set translatedText equal to sourceText."
        } else {
            "Set translatedText equal to sourceText."
        }

        val prompt = content {
            image(scaled)
            text(
                """
                Read ONLY the hardcoded subtitle / caption text overlaid inside this cropped video frame.
                Ignore logos, watermarks, UI icons, and background scenery.
                $scriptHint
                Preferred source language hint: $sourceLang. Target language: $targetLang.
                $translateRule
                $harakatRule
                If there is no readable subtitle text in the image, return empty strings for sourceText and translatedText and "none" for detectedLanguage.
                """.trimIndent()
            )
        }

        try {
            val jsonString = runWithFallback(primaryOcrModel, fallbackOcrModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (jsonString.isBlank()) {
                return@withContext GeminiOcrResult("", "", "none")
            }
            val json = JSONObject(jsonString)
            val srcText = json.optString("sourceText", "").trim()
            val transText = json.optString("translatedText", "").trim()
            val lang = json.optString("detectedLanguage", "none").trim().lowercase()
            val cleanedSrc = if (preserveHarakat) srcText else ArabicTextUtils.stripHarakat(srcText)
            val cleanedTrans = if (preserveHarakat) transText else ArabicTextUtils.stripHarakat(transText)
            GeminiOcrResult(
                sourceText = cleanedSrc,
                translatedText = cleanedTrans.ifBlank { cleanedSrc },
                detectedScript = if (ArabicTextUtils.containsArabic(cleanedSrc)) "ar" else lang,
            )
        } finally {
            if (scaled !== cropped && !scaled.isRecycled) scaled.recycle()
            if (!cropped.isRecycled && cropped !== frameBitmap) cropped.recycle()
        }
    }

    /**
     * Reads hardcoded subtitles from a batch of cropped JPEG video frames in ONE structured JSON
     * Gemini Vision request (8× faster and far fewer App Check token mints than live per-frame OCR).
     */
    suspend fun readHardcodedSubtitleBatch(
        frames: List<ScannedFramePayload>,
        scriptMode: String,
        sourceLang: String,
        targetLang: String,
        autoTranslate: Boolean,
        preserveHarakat: Boolean,
    ): Map<Int, GeminiOcrBatchItem> = withContext(Dispatchers.IO) {
        if (frames.isEmpty()) return@withContext emptyMap()
        requireFirebaseReady()

        val scriptHint = when (scriptMode) {
            "ar" -> "Focus strictly on Arabic (العربية) hardcoded subtitles, even if small, stylized, outlined, or decorative."
            "ja" -> "Focus on Japanese (日本語) hardcoded subtitles."
            "en" -> "Focus on English/Latin hardcoded subtitles."
            else -> "Detect the subtitle language automatically (Arabic, Japanese, English, or other)."
        }
        val translateRule = if (autoTranslate && !sourceLang.equals(targetLang, ignoreCase = true)) {
            "If the subtitle language differs from '$targetLang', translate it naturally into '$targetLang' in translatedText; otherwise set translatedText equal to sourceText."
        } else {
            "If the subtitle language is already '$targetLang' (for example Arabic → Arabic), set translatedText equal to sourceText."
        }
        val harakatRule = if (preserveHarakat && targetLang.equals("ar", ignoreCase = true)) {
            "Preserve clear Arabic diacritics only when present/helpful for natural pronunciation."
        } else {
            "Write clean Arabic without extra diacritics."
        }

        val instruction = buildString {
            appendLine("You will receive ${frames.size} cropped subtitle-band video frames in chronological order, each labeled with its Frame index.")
            appendLine("For EVERY frame, read ONLY the hardcoded subtitle/caption text overlaid inside that frame. Ignore logos, watermarks, UI icons, signs, and background scenery.")
            appendLine(scriptHint)
            appendLine("Preferred source language hint: $sourceLang. Target language: $targetLang.")
            appendLine(translateRule)
            appendLine(harakatRule)
            appendLine("If a frame has no readable subtitle text, return empty strings for sourceText and translatedText and \"none\" for detectedLanguage.")
            appendLine("Return an entry for EVERY Frame index provided.")
        }

        val prompt = content {
            text(instruction)
            for (frame in frames) {
                if (frame.jpegBytes.isNotEmpty()) {
                    text("Frame index=${frame.index}:")
                    inlineData(frame.jpegBytes, "image/jpeg")
                }
            }
        }

        val jsonString = runWithFallback(primaryOcrBatchModel, fallbackOcrBatchModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }
        if (jsonString.isBlank()) return@withContext emptyMap()

        val result = mutableMapOf<Int, GeminiOcrBatchItem>()
        val json = JSONObject(jsonString)
        val items = json.optJSONArray("items") ?: return@withContext emptyMap()
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            val idx = obj.optInt("index", -1)
            if (idx < 0) continue
            val srcText = obj.optString("sourceText", "").trim()
            val transText = obj.optString("translatedText", "").trim()
            val lang = obj.optString("detectedLanguage", "none").trim().lowercase()
            if (srcText.isBlank() && transText.isBlank()) continue
            val cleanedSrc = if (preserveHarakat) srcText else ArabicTextUtils.stripHarakat(srcText)
            val cleanedTrans = if (preserveHarakat) transText else ArabicTextUtils.stripHarakat(transText)
            val detected = if (ArabicTextUtils.containsArabic(cleanedSrc)) "ar" else lang
            result[idx] = GeminiOcrBatchItem(
                index = idx,
                sourceText = cleanedSrc,
                translatedText = cleanedTrans.ifBlank { cleanedSrc },
                detectedScript = detected,
            )
        }
        result
    }

    /**
     * Transcribes and translates a batch of extracted 16 kHz mono PCM16 speech segments in one
     * structured JSON Gemini request. Keeps payload well below the 20 MB inline limit.
     */
    suspend fun transcribeAndTranslateBatch(
        segments: List<StrippedSpeechSegment>,
        sourceLang: String,
        targetLang: String,
        preserveHarakat: Boolean,
    ): Map<Int, GeminiTranscriptItem> = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) return@withContext emptyMap()
        requireFirebaseReady()
        val sameLang = sourceLang.equals(targetLang, ignoreCase = true)

        val srcName = languageName(sourceLang)
        val tgtName = languageName(targetLang)
        val harakatRule = if (targetLang.equals("ar", ignoreCase = true) && preserveHarakat) {
            "Use natural, readable Modern Standard Arabic suitable for voice dubbing."
        } else {
            "Keep the output concise and natural for spoken dubbing."
        }

        val instruction = buildString {
            appendLine("You are an expert anime and movie subtitle transcriber and dubbing translator.")
            appendLine("You will receive ${segments.size} short audio clips from a video, each labeled with its Segment index.")
            appendLine("Expected spoken language: $srcName ($sourceLang).")
            if (sameLang) {
                appendLine("Transcribe the spoken dialogue accurately into sourceText and copy the exact same text into translatedText.")
            } else {
                appendLine("For each segment, accurately transcribe what is actually spoken in $srcName into sourceText, and provide a natural, fluent spoken-dubbing translation into $tgtName ($targetLang) in translatedText.")
            }
            appendLine(harakatRule)
            appendLine("If a clip contains ONLY background music, silence, laughter, screaming, or non-speech sound effects with no words, return empty strings for both sourceText and translatedText.")
            appendLine("NEVER invent placeholder text like 'Segment 1' or 'Voice 1'. Return every segment index provided.")
        }

        val prompt = content {
            text(instruction)
            for (seg in segments) {
                val wavBytes = pcm16FileToWavBytes(seg.pcm16kFile, sampleRate = 16_000, channels = 1)
                if (wavBytes.size > 44) {
                    text("Segment ${seg.index} (speaker ${seg.speakerLabel}):")
                    inlineData(wavBytes, "audio/wav")
                }
            }
        }

        val jsonString = runWithFallback(primaryAudioModel, fallbackAudioModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            Log.w(TAG, "Empty response for audio batch starting at segment ${segments.first().index}")
            return@withContext emptyMap()
        }

        val result = mutableMapOf<Int, GeminiTranscriptItem>()
        val json = JSONObject(jsonString)
        val items = json.optJSONArray("items") ?: return@withContext emptyMap()
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            val idx = obj.optInt("index", -1)
            if (idx < 0) continue
            val src = obj.optString("sourceText", "").trim()
            val tgt = obj.optString("translatedText", "").trim()
            val cleanedTgt = if (preserveHarakat) tgt else ArabicTextUtils.stripHarakat(tgt)
            if (src.isNotBlank() || cleanedTgt.isNotBlank()) {
                result[idx] = GeminiTranscriptItem(
                    index = idx,
                    sourceText = src,
                    translatedText = if (sameLang) src else cleanedTgt.ifBlank { src },
                )
            }
        }
        result
    }

    /**
     * Converts a raw headerless 16-bit little-endian mono PCM file into a valid WAV byte array.
     */
    private fun pcm16FileToWavBytes(pcmFile: File, sampleRate: Int, channels: Int): ByteArray {
        if (!pcmFile.exists()) return ByteArray(0)
        val pcmBytes = pcmFile.readBytes()
        val dataSize = pcmBytes.size
        val byteRate = sampleRate * channels * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put('R'.code.toByte())
            put('I'.code.toByte())
            put('F'.code.toByte())
            put('F'.code.toByte())
            putInt(36 + dataSize)
            put('W'.code.toByte())
            put('A'.code.toByte())
            put('V'.code.toByte())
            put('E'.code.toByte())
            put('f'.code.toByte())
            put('m'.code.toByte())
            put('t'.code.toByte())
            put(' '.code.toByte())
            putInt(16) // PCM chunk size
            putShort(1.toShort()) // PCM audio format
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort((channels * 2).toShort()) // block align
            putShort(16.toShort()) // bits per sample
            put('d'.code.toByte())
            put('a'.code.toByte())
            put('t'.code.toByte())
            put('a'.code.toByte())
            putInt(dataSize)
        }.array()
        val out = ByteArray(44 + dataSize)
        System.arraycopy(header, 0, out, 0, 44)
        System.arraycopy(pcmBytes, 0, out, 44, dataSize)
        return out
    }

    private fun languageName(code: String): String = when (code.lowercase()) {
        "ar" -> "Arabic"
        "ja" -> "Japanese"
        "en" -> "English"
        "es" -> "Spanish"
        "fr" -> "French"
        "de" -> "German"
        "tr" -> "Turkish"
        "ur" -> "Urdu"
        "hi" -> "Hindi"
        "ru" -> "Russian"
        "ko" -> "Korean"
        "zh" -> "Chinese"
        else -> code.uppercase()
    }
}
