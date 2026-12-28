package com.example.engine.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.example.engine.subtitle.ArabicTextUtils
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OcrResult(
    val text: String,
    val isNewLine: Boolean,
    val detectedScript: String = "en",
    val framesScanned: Int = 0,
    val usedHighContrastFallback: Boolean = false,
    val confidenceNote: String? = null,
)

/**
 * Offline hardcoded subtitle reader bundling BOTH English/Latin AND Japanese (日本語)
 * ML Kit Text Recognition v2 models. Automatically switches or combines recognizers based
 * on the selected OCR script and source language, upscales small subtitle bands, retries with
 * a high-contrast grayscale pass, and deduplicates consecutive identical captions.
 */
class HardcodedSubtitleReader {
    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val japaneseRecognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }

    private var lastRecognizedNormalized: String = ""
    private var lastEmitTimeMs: Long = 0L
    private var framesScanned: Int = 0

    suspend fun processFrame(
        frameBitmap: Bitmap,
        cropTopFraction: Float,
        cropBottomFraction: Float,
        scriptMode: String = "auto", // "auto", "en", "ja"
        sourceLangHint: String = "en",
        forceEmit: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): OcrResult? {
        val h = frameBitmap.height
        val w = frameBitmap.width
        if (w < 32 || h < 32) return null

        val safeTop = cropTopFraction.coerceIn(0.05f, 0.90f)
        val safeBottom = cropBottomFraction.coerceIn(safeTop + 0.08f, 1.0f)
        val topPx = (h * safeTop).toInt().coerceIn(0, h - 16)
        val bottomPx = (h * safeBottom).toInt().coerceIn(topPx + 16, h)
        val cropHeight = (bottomPx - topPx).coerceAtLeast(16)

        val cropped = runCatching {
            Bitmap.createBitmap(frameBitmap, 0, topPx, w, cropHeight)
        }.getOrNull() ?: return null

        framesScanned++
        val scaled = if (cropHeight < 180) {
            val scale = (220f / cropHeight).coerceIn(1.5f, 2.5f)
            runCatching {
                Bitmap.createScaledBitmap(cropped, (w * scale).toInt(), (cropHeight * scale).toInt(), true)
            }.getOrDefault(cropped)
        } else {
            cropped
        }

        val preferJapanese = when (scriptMode) {
            "ja" -> true
            "en" -> false
            else -> sourceLangHint.equals("ja", ignoreCase = true)
        }

        var enhanced: Bitmap? = null
        return try {
            // Pass 1: Preferred script on scaled crop
            var (cleaned, usedScript) = recognizeWithMode(scaled, scriptMode, preferJapanese)
            var usedContrast = false

            // Pass 2: High-contrast grayscale pass when captions sit on noisy anime/movie frames
            if (cleaned.length < 2) {
                enhanced = createHighContrastBitmap(scaled)
                val retry = recognizeWithMode(enhanced, scriptMode, preferJapanese)
                cleaned = retry.first
                usedScript = retry.second
                usedContrast = cleaned.length >= 2
            }

            if (cleaned.length < 2) {
                return OcrResult(
                    text = "",
                    isNewLine = false,
                    detectedScript = usedScript,
                    framesScanned = framesScanned,
                    confidenceNote = "No EN/JA caption detected (frame #$framesScanned).",
                )
            }

            val normalized = normalizeForCompare(cleaned)
            val similarity = jaccardOrCharSimilarity(normalized, lastRecognizedNormalized)
            val isNew = forceEmit || similarity < 0.72f || (nowMs - lastEmitTimeMs > 6_500L && normalized != lastRecognizedNormalized)

            if (isNew) {
                lastRecognizedNormalized = normalized
                lastEmitTimeMs = nowMs
            }

            OcrResult(
                text = cleaned,
                isNewLine = isNew,
                detectedScript = usedScript,
                framesScanned = framesScanned,
                usedHighContrastFallback = usedContrast,
            )
        } catch (t: Throwable) {
            OcrResult(
                text = "",
                isNewLine = false,
                framesScanned = framesScanned,
                confidenceNote = t.localizedMessage ?: "OCR frame skipped",
            )
        } finally {
            if (enhanced != null && !enhanced.isRecycled) enhanced.recycle()
            if (scaled !== cropped && !scaled.isRecycled) scaled.recycle()
            if (!cropped.isRecycled && cropped !== frameBitmap) cropped.recycle()
        }
    }

    private suspend fun recognizeWithMode(
        bitmap: Bitmap,
        scriptMode: String,
        preferJapanese: Boolean,
    ): Pair<String, String> {
        val image = InputImage.fromBitmap(bitmap, 0)
        if (scriptMode == "ja") {
            return runRecognizer(japaneseRecognizer, image, isJapanese = true) to "ja"
        }
        if (scriptMode == "en") {
            return runRecognizer(latinRecognizer, image, isJapanese = false) to "en"
        }
        // Auto mode: run preferred first, and fall back to the other if empty or garbled
        val primary = if (preferJapanese) {
            runRecognizer(japaneseRecognizer, image, isJapanese = true) to "ja"
        } else {
            runRecognizer(latinRecognizer, image, isJapanese = false) to "en"
        }
        if (primary.first.length >= 2) {
            // If Japanese model actually returned clear Japanese chars, keep it
            if (primary.second == "ja" && containsJapaneseChars(primary.first)) return primary
            if (primary.second == "en" && !looksGarbledLatin(primary.first)) return primary
        }
        val secondary = if (preferJapanese) {
            runRecognizer(latinRecognizer, image, isJapanese = false) to "en"
        } else {
            runRecognizer(japaneseRecognizer, image, isJapanese = true) to "ja"
        }
        return if (secondary.second == "ja" && containsJapaneseChars(secondary.first)) {
            secondary
        } else if (primary.first.length >= secondary.first.length) {
            primary
        } else {
            secondary
        }
    }

    private suspend fun runRecognizer(
        client: com.google.mlkit.vision.text.TextRecognizer,
        image: InputImage,
        isJapanese: Boolean,
    ): String {
        val visionText = client.process(image).awaitTask()
        val raw = visionText.textBlocks
            .sortedBy { it.boundingBox?.top ?: 0 }
            .joinToString(if (isJapanese) "" else " ") { block ->
                block.text.replace('\n', if (isJapanese) ' ' else ' ').trim()
            }
        return cleanOcrNoise(raw, isJapanese)
    }

    private fun containsJapaneseChars(text: String): Boolean =
        Regex("[\\u3040-\\u30FF\\u4E00-\\u9FFF]").containsMatchIn(text)

    private fun looksGarbledLatin(text: String): Boolean {
        val letters = text.count { it in 'A'..'Z' || it in 'a'..'z' }
        return text.isNotEmpty() && letters.toFloat() / text.length.toFloat() < 0.45f
    }

    private fun createHighContrastBitmap(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val saturation = ColorMatrix().apply { setSaturation(0f) }
        val contrast = 1.9f
        val offset = (-128f * (contrast - 1f))
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, offset,
                0f, contrast, 0f, 0f, offset,
                0f, 0f, contrast, 0f, offset,
                0f, 0f, 0f, 1f, 0f,
            )
        )
        saturation.postConcat(contrastMatrix)
        paint.colorFilter = ColorMatrixColorFilter(saturation)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }

    fun reset() {
        lastRecognizedNormalized = ""
        lastEmitTimeMs = 0L
        framesScanned = 0
    }

    fun close() {
        runCatching { latinRecognizer.close() }
        runCatching { japaneseRecognizer.close() }
    }

    private fun cleanOcrNoise(input: String, isJapanese: Boolean): String {
        var cleaned = input
            .replace("　", if (isJapanese) "" else " ")
            .replace(Regex("[|\\[\\]{}~^_`<>]+"), " ")
            .trim()
        cleaned = if (isJapanese && containsJapaneseChars(cleaned)) {
            cleaned.replace(Regex("\\s+"), " ").trim()
        } else {
            ArabicTextUtils.cleanSubtitleText(cleaned, preserveHarakat = true)
        }
        return cleaned
    }

    private fun normalizeForCompare(text: String): String {
        return ArabicTextUtils.stripHarakat(text)
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun jaccardOrCharSimilarity(a: String, b: String): Float {
        if (a.isBlank() || b.isBlank()) return 0f
        if (a == b) return 1f
        if (containsJapaneseChars(a) || containsJapaneseChars(b)) {
            // Character-level Jaccard works much better for unspaced Japanese sentences
            val sa = a.replace(" ", "").toSet()
            val sb = b.replace(" ", "").toSet()
            val inter = sa.intersect(sb).size.toFloat()
            val union = sa.union(sb).size.toFloat()
            return if (union > 0f) inter / union else 0f
        }
        val setA = a.split(" ").filter { it.isNotBlank() }.toSet()
        val setB = b.split(" ").filter { it.isNotBlank() }.toSet()
        if (setA.isEmpty() || setB.isEmpty()) return 0f
        val intersection = setA.intersect(setB).size.toFloat()
        val union = setA.union(setB).size.toFloat()
        return if (union > 0f) intersection / union else 0f
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result -> cont.resume(result) }
        addOnFailureListener { e -> cont.resumeWithException(e) }
        addOnCanceledListener { cont.cancel() }
    }
}
