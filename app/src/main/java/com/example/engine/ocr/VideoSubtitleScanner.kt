package com.example.engine.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.example.engine.ai.ScannedFramePayload
import com.example.engine.subtitle.ArabicTextUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class ScannedSubtitleFrame(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val jpegBytes: ByteArray,
)

data class ScannedRawCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val languageCode: String,
)

data class MergedSubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val languageCode: String,
    val isRtl: Boolean,
    val hasHarakat: Boolean,
)

data class SubtitleExtractionResult(
    val frames: List<ScannedSubtitleFrame>,
    val totalSampled: Int,
    val durationMs: Long,
    val message: String,
)

/**
 * Extracts and deduplicates cropped subtitle-band frames across an entire local video so they
 * can be OCR'd in compact Gemini Vision batches and saved as real-time local Room subtitles.
 */
class VideoSubtitleScanner(private val context: Context) {

    /**
     * Walks the video timeline using [MediaMetadataRetriever], crops strictly to the user's
     * subtitle band, skips flat/unchanged frames using a compact grayscale signature, and returns
     * JPEG-encoded candidate frames ready for batched Vision OCR.
     */
    suspend fun extractCandidateFrames(
        videoUriString: String,
        cropTopFraction: Float,
        cropBottomFraction: Float,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): SubtitleExtractionResult = withContext(Dispatchers.IO) {
        val safeTop = cropTopFraction.coerceIn(0.05f, 0.90f)
        val safeBottom = cropBottomFraction.coerceIn(safeTop + 0.08f, 1.0f)

        val retriever = MediaMetadataRetriever()
        try {
            val uri = Uri.parse(videoUriString)
            retriever.setDataSource(context, uri)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L

            if (durationMs <= 0L) {
                return@withContext SubtitleExtractionResult(
                    frames = emptyList(),
                    totalSampled = 0,
                    durationMs = 0L,
                    message = "Could not read video duration.",
                )
            }

            // Adaptive sampling keeps short clips super crisp while bounding long episodes/movies
            val sampleStepMs = when {
                durationMs <= 5 * 60_000L -> 900L
                durationMs <= 15 * 60_000L -> 1_200L
                durationMs <= 35 * 60_000L -> 1_500L
                else -> (durationMs / 1_400L).coerceIn(1_800L, 3_000L)
            }
            val srcWidth = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 960
            val srcHeight = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 540
            val scaleForRetrieve = if (srcWidth > 960) 960f / srcWidth.toFloat() else 1f
            val retrieveW = (srcWidth * scaleForRetrieve).roundToInt().coerceAtLeast(160)
            val retrieveH = (srcHeight * scaleForRetrieve).roundToInt().coerceAtLeast(90)

            val candidateFrames = mutableListOf<ScannedSubtitleFrame>()
            var lastSignature: IntArray? = null
            var lastCandidateIndex = -1
            var sampled = 0
            var timeMs = 0L

            while (timeMs < durationMs) {
                currentCoroutineContext().ensureActive()
                sampled++
                val pct = (timeMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 0.99f)
                if (sampled == 1 || sampled % 3 == 0) {
                    onProgress(
                        pct * 0.45f,
                        "Sampling video frames… ${(pct * 100).toInt()}% (${candidateFrames.size} unique)",
                    )
                }

                val frame = retrieveFrame(retriever, timeMs * 1_000L, retrieveW, retrieveH)
                if (frame != null) {
                    var cropped: Bitmap? = null
                    var prepared: Bitmap? = null
                    try {
                        val h = frame.height
                        val w = frame.width
                        val topPx = (h * safeTop).toInt().coerceIn(0, (h - 16).coerceAtLeast(0))
                        val bottomPx = (h * safeBottom).toInt().coerceIn((topPx + 16).coerceAtMost(h), h)
                        val cropH = (bottomPx - topPx).coerceAtLeast(1)

                        cropped = Bitmap.createBitmap(frame, 0, topPx, w, cropH)
                        val sig = computeBandSignature(cropped)
                        val hasContrast = signatureContrastRange(sig) >= 22

                        if (!hasContrast) {
                            // Uniform/blank subtitle area — reset lastSignature so next caption registers cleanly
                            lastSignature = null
                            lastCandidateIndex = -1
                        } else {
                            val diff = lastSignature?.let { compareSignatures(it, sig) }
                            val isSameAsPrevious = diff != null && diff.meanAbsDiff < 10.5f && diff.changedPixelFraction < 0.09f
                            if (isSameAsPrevious && lastCandidateIndex in candidateFrames.indices) {
                                // Same subtitle still displayed — extend its duration without calling Gemini again
                                val prev = candidateFrames[lastCandidateIndex]
                                candidateFrames[lastCandidateIndex] = prev.copy(
                                    endMs = (timeMs + sampleStepMs).coerceAtMost(durationMs),
                                )
                            } else {
                                // Upscale thin bands slightly so small Arabic dots & harakat stay legible in JPEG
                                val targetW = when {
                                    cropH < 140 -> (w * (180f / cropH).coerceIn(1.2f, 2.0f)).roundToInt().coerceAtMost(1024)
                                    w > 960 -> 960
                                    else -> w
                                }
                                val targetH = ((cropH.toFloat() / w.toFloat()) * targetW).roundToInt().coerceAtLeast(32)
                                prepared = if (targetW != w || targetH != cropH) {
                                    Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
                                } else {
                                    cropped
                                }
                                val jpegBytes = compressToJpeg(prepared, quality = 82)
                                if (jpegBytes.isNotEmpty()) {
                                    val newIdx = candidateFrames.size
                                    candidateFrames.add(
                                        ScannedSubtitleFrame(
                                            index = newIdx,
                                            startMs = timeMs,
                                            endMs = (timeMs + sampleStepMs).coerceAtMost(durationMs),
                                            jpegBytes = jpegBytes,
                                        )
                                    )
                                    lastSignature = sig
                                    lastCandidateIndex = newIdx
                                }
                            }
                        }
                    } finally {
                        if (prepared != null && prepared !== cropped && !prepared.isRecycled) prepared.recycle()
                        if (cropped != null && cropped !== frame && !cropped.isRecycled) cropped.recycle()
                        if (!frame.isRecycled) frame.recycle()
                    }
                }
                timeMs += sampleStepMs
            }

            onProgress(0.45f, "Found ${candidateFrames.size} unique frames out of $sampled sampled.")
            SubtitleExtractionResult(
                frames = candidateFrames,
                totalSampled = sampled,
                durationMs = durationMs,
                message = if (candidateFrames.isEmpty()) {
                    "No subtitle changes detected inside the crop band. Adjust Top/Bottom sliders over the subtitles."
                } else {
                    "Extracted ${candidateFrames.size} candidate frames."
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SubtitleExtractionResult(
                frames = emptyList(),
                totalSampled = 0,
                durationMs = 0L,
                message = "Could not scan video frames: ${e.localizedMessage ?: "unknown error"}",
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun retrieveFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        targetW: Int,
        targetH: Int,
    ): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST,
                targetW,
                targetH,
            )
        } else {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
        }
    }.getOrNull()

    private fun compressToJpeg(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream(24 * 1024)
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    private fun computeBandSignature(cropped: Bitmap): IntArray {
        val gridW = 64
        val gridH = 16
        val tiny = Bitmap.createScaledBitmap(cropped, gridW, gridH, true)
        return try {
            val pixels = IntArray(gridW * gridH)
            tiny.getPixels(pixels, 0, gridW, 0, 0, gridW, gridH)
            IntArray(pixels.size) { i ->
                val c = pixels[i]
                (Color.red(c) * 30 + Color.green(c) * 59 + Color.blue(c) * 11) / 100
            }
        } finally {
            if (tiny !== cropped && !tiny.isRecycled) tiny.recycle()
        }
    }

    companion object {
        data class SignatureDiff(val meanAbsDiff: Float, val changedPixelFraction: Float)

        fun signatureContrastRange(sig: IntArray): Int {
            if (sig.isEmpty()) return 0
            var minV = 255
            var maxV = 0
            for (v in sig) {
                if (v < minV) minV = v
                if (v > maxV) maxV = v
            }
            return maxV - minV
        }

        fun compareSignatures(a: IntArray, b: IntArray): SignatureDiff {
            val n = minOf(a.size, b.size)
            if (n == 0) return SignatureDiff(255f, 1f)
            var sumDiff = 0L
            var changed = 0
            for (i in 0 until n) {
                val d = abs(a[i] - b[i])
                sumDiff += d
                if (d >= 26) changed++
            }
            return SignatureDiff(
                meanAbsDiff = sumDiff.toFloat() / n.toFloat(),
                changedPixelFraction = changed.toFloat() / n.toFloat(),
            )
        }

        fun toPayloads(batch: List<ScannedSubtitleFrame>): List<ScannedFramePayload> =
            batch.map { ScannedFramePayload(index = it.index, jpegBytes = it.jpegBytes) }

        /**
         * Merges consecutive OCR'd frames carrying the same subtitle line into single clean,
         * non-overlapping timed cues suitable for real-time Room subtitle playback & TTS dubbing.
         */
        fun mergeScannedSubtitleCues(
            rawCues: List<ScannedRawCue>,
            preserveHarakat: Boolean,
            minCueDurationMs: Long = 800L,
            maxGapToMergeMs: Long = 1_300L,
        ): List<MergedSubtitleCue> {
            val sorted = rawCues
                .mapNotNull { cue ->
                    val cleaned = ArabicTextUtils.cleanSubtitleText(cue.text, preserveHarakat)
                    if (cleaned.length < 2) null
                    else cue.copy(text = cleaned)
                }
                .sortedBy { it.startMs }

            if (sorted.isEmpty()) return emptyList()

            val merged = mutableListOf<MergedSubtitleCue>()
            for (cue in sorted) {
                val prev = merged.lastOrNull()
                val gap = if (prev != null) cue.startMs - prev.endMs else Long.MAX_VALUE
                if (prev != null && gap <= maxGapToMergeMs && textsSimilar(prev.text, cue.text)) {
                    // Prefer the slightly longer/richer reading (e.g., full Arabic words over partial fade-in)
                    val bestText = if (cue.text.length > prev.text.length + 2) cue.text else prev.text
                    merged[merged.lastIndex] = prev.copy(
                        endMs = maxOf(prev.endMs, cue.endMs),
                        text = bestText,
                        hasHarakat = ArabicTextUtils.containsHarakat(bestText),
                        isRtl = ArabicTextUtils.isMostlyRtl(bestText),
                    )
                } else {
                    val safeEnd = maxOf(cue.endMs, cue.startMs + minCueDurationMs)
                    val safeLang = cue.languageCode.ifBlank { ArabicTextUtils.detectLanguageCode(cue.text) }
                    merged.add(
                        MergedSubtitleCue(
                            startMs = cue.startMs,
                            endMs = safeEnd,
                            text = cue.text,
                            languageCode = safeLang,
                            isRtl = ArabicTextUtils.isMostlyRtl(cue.text),
                            hasHarakat = ArabicTextUtils.containsHarakat(cue.text),
                        )
                    )
                }
            }

            // Prevent overlapping windows so TTS cues trigger cleanly without stepping on each other
            for (i in 0 until merged.lastIndex) {
                val curr = merged[i]
                val next = merged[i + 1]
                if (curr.endMs > next.startMs - 50L) {
                    val clampedEnd = (next.startMs - 50L).coerceAtLeast(curr.startMs + 250L)
                    merged[i] = curr.copy(endMs = clampedEnd)
                }
            }
            return merged
        }

        private fun normalizeForMerge(text: String): String =
            ArabicTextUtils.stripHarakat(text)
                .lowercase(Locale.ROOT)
                .replace(Regex("[^\\p{L}\\p{N}\\s]"), "")
                .replace(Regex("\\s+"), " ")
                .trim()

        internal fun textsSimilar(a: String, b: String): Boolean {
            val na = normalizeForMerge(a)
            val nb = normalizeForMerge(b)
            if (na.isBlank() || nb.isBlank()) return false
            if (na == nb) return true
            if (na.length >= 6 && nb.length >= 6 && (na.contains(nb) || nb.contains(na))) return true

            val wordsA = na.split(" ").filter { it.isNotBlank() }.toSet()
            val wordsB = nb.split(" ").filter { it.isNotBlank() }.toSet()
            if (wordsA.size >= 2 && wordsB.size >= 2) {
                val inter = wordsA.intersect(wordsB).size.toFloat()
                val union = wordsA.union(wordsB).size.toFloat()
                if (union > 0f && inter / union >= 0.72f) return true
            }

            // Character bigram overlap handles Japanese and Arabic morphological variants well
            val bgA = bigrams(na.replace(" ", ""))
            val bgB = bigrams(nb.replace(" ", ""))
            if (bgA.isEmpty() || bgB.isEmpty()) return false
            val inter = bgA.intersect(bgB).size.toFloat()
            val union = bgA.union(bgB).size.toFloat()
            return union > 0f && inter / union >= 0.70f
        }

        private fun bigrams(s: String): Set<String> {
            if (s.length < 2) return if (s.isEmpty()) emptySet() else setOf(s)
            return (0 until s.length - 1).mapTo(HashSet()) { s.substring(it, it + 2) }
        }
    }
}
