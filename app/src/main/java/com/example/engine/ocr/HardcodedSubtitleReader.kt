package com.example.engine.ocr

import android.graphics.Bitmap
import com.example.engine.subtitle.ArabicTextUtils
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OcrResult(
    val text: String,
    val isNewLine: Boolean,
    val confidenceNote: String? = null,
)

/**
 * Fully offline on-device hardcoded subtitle reader powered by ML Kit Text Recognition.
 * Crops the user-selected lower video band from a TextureView frame and deduplicates
 * consecutive identical captions so TTS speaks each new line exactly once.
 */
class HardcodedSubtitleReader {
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private var lastRecognizedNormalized: String = ""
    private var lastEmitTimeMs: Long = 0L

    suspend fun processFrame(
        frameBitmap: Bitmap,
        cropTopFraction: Float,
        cropBottomFraction: Float,
        nowMs: Long = System.currentTimeMillis(),
    ): OcrResult? {
        val h = frameBitmap.height
        val w = frameBitmap.width
        if (w < 32 || h < 32) return null

        val topPx = (h * cropTopFraction.coerceIn(0.05f, 0.92f)).toInt()
        val bottomPx = (h * cropBottomFraction.coerceIn(cropTopFraction + 0.06f, 1.0f)).toInt()
        val cropHeight = (bottomPx - topPx).coerceAtLeast(16).coerceAtMost(h - topPx)

        val cropped = runCatching {
            Bitmap.createBitmap(frameBitmap, 0, topPx, w, cropHeight)
        }.getOrNull() ?: return null

        return try {
            val image = InputImage.fromBitmap(cropped, 0)
            val visionText = recognizer.process(image).awaitTask()
            val raw = visionText.textBlocks
                .sortedBy { it.boundingBox?.top ?: 0 }
                .joinToString(" ") { block -> block.text.replace('\n', ' ').trim() }
            val cleaned = cleanOcrNoise(raw)
            if (cleaned.length < 2) {
                return null
            }

            val normalized = normalizeForCompare(cleaned)
            val similarity = jaccardSimilarity(normalized, lastRecognizedNormalized)
            val isNew = similarity < 0.72f || (nowMs - lastEmitTimeMs > 6_500L && cleaned != lastRecognizedNormalized)

            if (isNew) {
                lastRecognizedNormalized = normalized
                lastEmitTimeMs = nowMs
            }

            OcrResult(
                text = cleaned,
                isNewLine = isNew,
            )
        } catch (t: Throwable) {
            OcrResult(
                text = "",
                isNewLine = false,
                confidenceNote = t.localizedMessage ?: "OCR frame skipped",
            )
        } finally {
            if (!cropped.isRecycled && cropped !== frameBitmap) {
                cropped.recycle()
            }
        }
    }

    fun reset() {
        lastRecognizedNormalized = ""
        lastEmitTimeMs = 0L
    }

    fun close() {
        runCatching { recognizer.close() }
    }

    private fun cleanOcrNoise(input: String): String {
        val noArtifacts = input
            .replace(Regex("[|\\[\\]{}~^_`]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return ArabicTextUtils.cleanSubtitleText(noArtifacts, preserveHarakat = true)
    }

    private fun normalizeForCompare(text: String): String {
        return ArabicTextUtils.stripHarakat(text)
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun jaccardSimilarity(a: String, b: String): Float {
        if (a.isBlank() || b.isBlank()) return 0f
        if (a == b) return 1f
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
