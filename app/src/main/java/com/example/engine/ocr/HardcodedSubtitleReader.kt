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
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OcrResult(
    val text: String,
    val isNewLine: Boolean,
    val framesScanned: Int = 0,
    val usedHighContrastFallback: Boolean = false,
    val confidenceNote: String? = null,
)

/**
 * Offline hardcoded subtitle reader powered by ML Kit Text Recognition.
 * Captures the exact normalized crop band, upscales small subtitle strips for sharp recognition,
 * retries with a high-contrast grayscale pass if burned-in captions sit on busy video frames,
 * and deduplicates consecutive identical captions so TTS speaks each new line exactly once.
 */
class HardcodedSubtitleReader {
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private var lastRecognizedNormalized: String = ""
    private var lastEmitTimeMs: Long = 0L
    private var framesScanned: Int = 0

    suspend fun processFrame(
        frameBitmap: Bitmap,
        cropTopFraction: Float,
        cropBottomFraction: Float,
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

        var enhanced: Bitmap? = null
        return try {
            // Pass 1: Standard scaled crop
            var cleaned = runMlKit(scaled)
            var usedContrast = false

            // Pass 2: High-contrast grayscale pass when white/yellow captions sit over complex scenery
            if (cleaned.length < 2) {
                enhanced = createHighContrastBitmap(scaled)
                cleaned = runMlKit(enhanced)
                usedContrast = cleaned.length >= 2
            }

            if (cleaned.length < 2) {
                return OcrResult(
                    text = "",
                    isNewLine = false,
                    framesScanned = framesScanned,
                    confidenceNote = "No caption text in crop band (frame #$framesScanned).",
                )
            }

            val normalized = normalizeForCompare(cleaned)
            val similarity = jaccardSimilarity(normalized, lastRecognizedNormalized)
            val isNew = forceEmit || similarity < 0.72f || (nowMs - lastEmitTimeMs > 6_500L && normalized != lastRecognizedNormalized)

            if (isNew) {
                lastRecognizedNormalized = normalized
                lastEmitTimeMs = nowMs
            }

            OcrResult(
                text = cleaned,
                isNewLine = isNew,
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

    private suspend fun runMlKit(bitmap: Bitmap): String {
        val image = InputImage.fromBitmap(bitmap, 0)
        val visionText = recognizer.process(image).awaitTask()
        val raw = visionText.textBlocks
            .sortedBy { it.boundingBox?.top ?: 0 }
            .joinToString(" ") { block -> block.text.replace('\n', ' ').trim() }
        return cleanOcrNoise(raw)
    }

    /** Boosts contrast & desaturates so white/yellow hardcoded captions pop cleanly off backgrounds. */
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
        runCatching { recognizer.close() }
    }

    private fun cleanOcrNoise(input: String): String {
        val noArtifacts = input
            .replace(Regex("[|\\[\\]{}~^_`<>]+"), " ")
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
