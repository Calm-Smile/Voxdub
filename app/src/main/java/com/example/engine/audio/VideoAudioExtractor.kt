package com.example.engine.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

data class StrippedSpeechSegment(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val speakerLabel: String,
    val pitchHz: Float?,
    val rmsEnergy: Float,
    val pcm16kFile: File,
)

data class VideoAudioStripResult(
    val fullWavFile: File?,
    val sampleRate: Int,
    val totalDurationMs: Long,
    val segments: List<StrippedSpeechSegment>,
    val speakerPitchesHz: Map<String, Float>,
    val message: String,
)

/**
 * Streams the audio track directly from a local video file offline using MediaExtractor + MediaCodec.
 * Resamples frame-by-frame to 16 kHz mono PCM with constant memory (< 2 MB RAM even for 3-hour movies),
 * performs adaptive Energy Voice Activity Detection (VAD) with NO artificial 40-segment or 3-minute cap,
 * profiles each speech segment's YIN pitch (Hz) + ZCR brightness, and clusters speakers automatically
 * into up to 8 distinct voice profiles using [VoiceClusterer].
 */
class VideoAudioExtractor(
    private val context: Context,
    private val pitchProfiler: AudioPitchProfiler,
) {
    private val targetRate = 16_000
    private val frameSize = targetRate / 50 // 320 samples = 20 ms

    suspend fun stripAndSegmentVideoAudio(
        videoUriString: String,
        maxDurationMs: Long = Long.MAX_VALUE,
        onProgress: (String) -> Unit = {},
    ): VideoAudioStripResult = withContext(Dispatchers.IO) {
        if (videoUriString.isBlank()) {
            return@withContext VideoAudioStripResult(
                fullWavFile = null,
                sampleRate = targetRate,
                totalDurationMs = 0L,
                segments = emptyList(),
                speakerPitchesHz = emptyMap(),
                message = "Open a local video file first to strip its audio track.",
            )
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val workDir = File(context.cacheDir, "voxdub_strip").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }

        try {
            onProgress("Opening video audio track…")
            extractor.setDataSource(context, Uri.parse(videoUriString), null)
            val audioInfo = pitchProfiler.selectAudioTrack(extractor)
                ?: return@withContext VideoAudioStripResult(
                    null, targetRate, 0L, emptyList(), emptyMap(),
                    "This video has no audio track to strip.",
                )

            val trackDurationMs = audioInfo.durationMs.coerceAtLeast(0L)
            codec = MediaCodec.createDecoderByType(audioInfo.mime)
            codec.configure(audioInfo.format, null, null, 0)
            codec.start()

            val srcRate = audioInfo.sampleRate
            val channels = audioInfo.channels
            val resampleRatio = srcRate.toDouble() / targetRate.toDouble()
            var resamplePhase = 0.0

            // Streaming buffers (constant low memory even for 2-3 hour movies!)
            val frameBuf = FloatArray(frameSize)
            var framePos = 0
            var totalFrames16k = 0L

            // Pre-roll ring buffer (4 frames = 80 ms) so word onsets aren't clipped
            val preRollFrames = 4
            val preRollRing = Array(preRollFrames) { FloatArray(frameSize) }
            var preRollWriteIdx = 0
            var preRollFilled = 0

            // Online adaptive noise floor state
            val warmupEnergies = ArrayList<Float>(120)
            var noiseFloor = 0.012f
            var peakRef = 0.08f
            var calibrated = false

            // Streaming VAD state
            val maxHangoverFrames = 24 // ~480 ms inside a sentence
            val minSpeechFrames = 20   // >= 400 ms
            val maxSegFrames = 320     // <= 6.4s per cue for crisp dubbing
            var inSpeech = false
            var silenceRun = 0
            var segStartFrame = 0L
            val segSamples = FloatArray(maxSegFrames * frameSize)
            var segWritePos = 0

            data class RawSegMeta(
                val index: Int,
                val startMs: Long,
                val endMs: Long,
                val pitchHz: Float?,
                val rms: Float,
                val zcr: Float,
                val brightness: Float,
                val file: File,
            )
            val rawSegments = mutableListOf<RawSegMeta>()

            fun flushSegment(endFrameExclusive: Long) {
                val segFrames = segWritePos / frameSize
                if (segFrames >= minSpeechFrames && segWritePos >= targetRate / 3) {
                    val slice = segSamples.copyOf(segWritePos)
                    val idx = rawSegments.size
                    val startMs = (segStartFrame * 20L).coerceAtLeast(0L)
                    val endMs = (endFrameExclusive * 20L).coerceAtLeast(startMs + 400L)
                    val rms = computeRms(slice)
                    val zcr = computeZcr(slice)
                    val brightness = pitchProfiler.computeSpectralBrightness(slice)
                    val pitch = pitchProfiler.estimateMedianPitchYin(slice, targetRate)
                    val segFile = File(workDir, "seg_$idx.pcm")
                    writeRawPcm16(segFile, slice)
                    rawSegments.add(RawSegMeta(idx, startMs, endMs, pitch, rms, zcr, brightness, segFile))
                }
                segWritePos = 0
                inSpeech = false
                silenceRun = 0
            }

            fun onFullFrameReady(frameIndex: Long) {
                var sumSq = 0.0
                for (i in 0 until frameSize) {
                    val s = frameBuf[i]
                    sumSq += s * s
                }
                val energy = sqrt(sumSq / frameSize).toFloat()

                if (!calibrated) {
                    warmupEnergies.add(energy)
                    if (warmupEnergies.size >= 100) {
                        val sorted = warmupEnergies.sorted()
                        noiseFloor = sorted[(sorted.size * 0.25f).toInt()].coerceIn(0.004f, 0.06f)
                        peakRef = sorted[(sorted.size * 0.90f).toInt()].coerceAtLeast(0.04f)
                        calibrated = true
                    }
                } else {
                    if (!inSpeech) {
                        noiseFloor = (noiseFloor * 0.992f + energy.coerceAtMost(noiseFloor * 2.5f) * 0.008f)
                            .coerceIn(0.004f, 0.08f)
                    }
                    if (energy > peakRef) {
                        peakRef = peakRef * 0.90f + energy * 0.10f
                    } else {
                        peakRef = (peakRef * 0.9995f).coerceAtLeast(noiseFloor * 3f).coerceAtLeast(0.035f)
                    }
                }

                val threshold = (noiseFloor * 2.4f)
                    .coerceAtLeast(0.014f)
                    .coerceAtMost((peakRef * 0.34f).coerceAtLeast(0.02f))
                val active = energy >= threshold

                if (active) {
                    if (!inSpeech) {
                        inSpeech = true
                        val preFramesToCopy = preRollFilled.coerceAtMost(preRollFrames)
                        segStartFrame = (frameIndex - preFramesToCopy).coerceAtLeast(0L)
                        segWritePos = 0
                        val startRing = (preRollWriteIdx - preFramesToCopy + preRollFrames) % preRollFrames
                        for (p in 0 until preFramesToCopy) {
                            val ringFrame = preRollRing[(startRing + p) % preRollFrames]
                            System.arraycopy(ringFrame, 0, segSamples, segWritePos, frameSize)
                            segWritePos += frameSize
                        }
                    }
                    if (segWritePos + frameSize <= segSamples.size) {
                        System.arraycopy(frameBuf, 0, segSamples, segWritePos, frameSize)
                        segWritePos += frameSize
                    }
                    silenceRun = 0
                    if (segWritePos >= maxSegFrames * frameSize) {
                        flushSegment(frameIndex + 1)
                    }
                } else if (inSpeech) {
                    if (segWritePos + frameSize <= segSamples.size) {
                        System.arraycopy(frameBuf, 0, segSamples, segWritePos, frameSize)
                        segWritePos += frameSize
                    }
                    silenceRun++
                    if (silenceRun >= maxHangoverFrames || segWritePos >= maxSegFrames * frameSize) {
                        // Trim trailing silence down to ~120ms (6 frames)
                        val trimFrames = (silenceRun - 6).coerceAtLeast(0)
                        val trimmedSamples = (segWritePos - trimFrames * frameSize).coerceAtLeast(0)
                        segWritePos = trimmedSamples
                        flushSegment((frameIndex + 1 - trimFrames).coerceAtLeast(segStartFrame + 1))
                    }
                }

                // Update pre-roll ring buffer
                System.arraycopy(frameBuf, 0, preRollRing[preRollWriteIdx], 0, frameSize)
                preRollWriteIdx = (preRollWriteIdx + 1) % preRollFrames
                if (preRollFilled < preRollFrames) preRollFilled++
            }

            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            var lastProgressEmitMs = 0L
            val maxTimeUs = if (maxDurationMs == Long.MAX_VALUE) Long.MAX_VALUE else maxDurationMs * 1000L

            onProgress("Scanning full video audio track…")
            while (true) {
                coroutineContext.ensureActive()
                if (!sawInputEos) {
                    val inputIndex = codec.dequeueInputBuffer(10_000L)
                    if (inputIndex >= 0) {
                        val buf = codec.getInputBuffer(inputIndex)
                        if (buf != null) {
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0 || extractor.sampleTime > maxTimeUs) {
                                codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(info, 10_000L)
                if (outIndex >= 0) {
                    val outBuf = codec.getOutputBuffer(outIndex)
                    if (outBuf != null && info.size > 0) {
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val frameCount = shortBuf.remaining() / channels
                        var f = 0
                        while (f < frameCount) {
                            if (resamplePhase <= 0.0) {
                                var sum = 0f
                                for (c in 0 until channels) {
                                    sum += shortBuf.get(f * channels + c) / 32768f
                                }
                                frameBuf[framePos++] = sum / channels
                                if (framePos == frameSize) {
                                    onFullFrameReady(totalFrames16k)
                                    totalFrames16k++
                                    framePos = 0
                                }
                                resamplePhase += resampleRatio
                            }
                            resamplePhase -= 1.0
                            f++
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)

                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastProgressEmitMs >= 1000L) {
                        lastProgressEmitMs = nowMs
                        val curMs = totalFrames16k * 20L
                        val pct = if (trackDurationMs > 0L) {
                            ((curMs * 100L) / trackDurationMs).coerceIn(0L, 99L)
                        } else null
                        val timeText = if (trackDurationMs > 0L) {
                            "${formatShortHms(curMs)} / ${formatShortHms(trackDurationMs)} ($pct%)"
                        } else {
                            formatShortHms(curMs)
                        }
                        onProgress("Scanning $timeText • ${rawSegments.size} segments found…")
                    }

                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }

            if (inSpeech && segWritePos >= targetRate / 3) {
                flushSegment(totalFrames16k)
            }

            val totalDurMs = (totalFrames16k * 20L).coerceAtLeast(trackDurationMs)
            if (totalFrames16k < 25L) {
                return@withContext VideoAudioStripResult(
                    null, targetRate, 0L, emptyList(), emptyMap(),
                    "Audio track was too short or empty to analyze.",
                )
            }
            if (rawSegments.isEmpty()) {
                return@withContext VideoAudioStripResult(
                    null, targetRate, totalDurMs, emptyList(), emptyMap(),
                    "Scanned ${formatShortHms(totalDurMs)} of audio, but no clear spoken dialogue segments were detected.",
                )
            }

            onProgress("Clustering ${rawSegments.size} segments into distinct speaker voices…")
            val clusterSamples = rawSegments.mapNotNull { seg ->
                val pitch = seg.pitchHz ?: return@mapNotNull null
                VoiceClusterer.Sample(
                    id = seg.index.toLong(),
                    startMs = seg.startMs,
                    endMs = seg.endMs,
                    pitchHz = pitch,
                    rmsEnergy = seg.rms,
                    zcr = seg.zcr,
                    spectralBrightness = seg.brightness,
                )
            }
            val clustered = VoiceClusterer.cluster(
                samples = clusterSamples,
                labelPrefix = "Voice",
                maxClusters = 8,
            )

            // Propagate nearest voiced cluster to any unvoiced short segments
            var lastKnownLabel = clustered.clusters.firstOrNull()?.label ?: "Voice 1"
            val segments = rawSegments.map { seg ->
                val label = clustered.labelBySampleId[seg.index.toLong()] ?: lastKnownLabel
                lastKnownLabel = label
                StrippedSpeechSegment(
                    index = seg.index,
                    startMs = seg.startMs,
                    endMs = seg.endMs,
                    speakerLabel = label,
                    pitchHz = seg.pitchHz,
                    rmsEnergy = seg.rms,
                    pcm16kFile = seg.file,
                )
            }

            val speakerMedians = clustered.clusters.associate { it.label to it.medianPitchHz }

            VideoAudioStripResult(
                fullWavFile = null,
                sampleRate = targetRate,
                totalDurationMs = totalDurMs,
                segments = segments,
                speakerPitchesHz = speakerMedians,
                message = "Scanned ${formatShortHms(totalDurMs)} → found ${segments.size} speech segments across ${speakerMedians.size.coerceAtLeast(1)} distinct voice(s).",
            )
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            VideoAudioStripResult(
                fullWavFile = null,
                sampleRate = targetRate,
                totalDurationMs = 0L,
                segments = emptyList(),
                speakerPitchesHz = emptyMap(),
                message = "Audio strip failed: ${t.localizedMessage ?: "unsupported audio codec"}",
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    fun cleanupTempFiles() {
        runCatching {
            File(context.cacheDir, "voxdub_strip").deleteRecursively()
        }
    }

    private fun computeRms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sumSq = 0.0
        for (s in samples) sumSq += s * s
        return sqrt(sumSq / samples.size).toFloat()
    }

    private fun computeZcr(samples: FloatArray): Float {
        if (samples.size < 2) return 0f
        var crossings = 0
        for (i in 1 until samples.size) {
            if ((samples[i] >= 0f && samples[i - 1] < 0f) || (samples[i] < 0f && samples[i - 1] >= 0f)) {
                crossings++
            }
        }
        return crossings.toFloat() / (samples.size - 1).toFloat()
    }

    private fun writeRawPcm16(outFile: File, samples: FloatArray) {
        var peak = 0f
        for (s in samples) {
            val a = kotlin.math.abs(s)
            if (a > peak) peak = a
        }
        val gain = if (peak in 0.008f..0.65f) {
            (0.78f / peak).coerceIn(1f, 6f)
        } else {
            1f
        }
        val bytes = ByteArray(samples.size * 2)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val pcm = ((s * gain).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            bb.putShort(pcm)
        }
        FileOutputStream(outFile).use { it.write(bytes) }
    }

    private fun formatShortHms(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }
}
