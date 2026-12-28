package com.example.engine.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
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
 * Strips the audio track directly from a local video file offline using MediaExtractor + MediaCodec,
 * resamples to 16 kHz mono 16-bit PCM, performs Energy + ZCR Voice Activity Detection (VAD) to
 * isolate exact speech segments (startMs..endMs), analyzes every segment's YIN pitch (Hz), and
 * clusters speakers automatically by vocal pitch register.
 */
class VideoAudioExtractor(
    private val context: Context,
    private val pitchProfiler: AudioPitchProfiler,
) {
    private val targetRate = 16_000

    suspend fun stripAndSegmentVideoAudio(
        videoUriString: String,
        maxDurationMs: Long = 180_000L, // Cap initial strip at 3 minutes so RAM & cache stay bounded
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
        try {
            onProgress("Opening video audio track…")
            extractor.setDataSource(context, Uri.parse(videoUriString), null)
            val audioInfo = pitchProfiler.selectAudioTrack(extractor)
                ?: return@withContext VideoAudioStripResult(
                    null, targetRate, 0L, emptyList(), emptyMap(),
                    "This video has no audio track to strip.",
                )

            codec = MediaCodec.createDecoderByType(audioInfo.mime)
            codec.configure(audioInfo.format, null, null, 0)
            codec.start()

            val srcRate = audioInfo.sampleRate
            val channels = audioInfo.channels
            val workDir = File(context.cacheDir, "voxdub_strip").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            val fullWav = File(workDir, "stripped_full_16k.wav")

            onProgress("Decoding & resampling audio to 16 kHz mono…")
            val pcmFloatChunks = ArrayList<Float>(16_000 * 30)
            val maxSamples16k = ((maxDurationMs / 1000L) * targetRate).toInt()
            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            var decodedFrames = 0L
            val resampleRatio = srcRate.toDouble() / targetRate.toDouble()
            var resamplePhase = 0.0

            while (pcmFloatChunks.size < maxSamples16k) {
                if (!sawInputEos) {
                    val inputIndex = codec.dequeueInputBuffer(10_000L)
                    if (inputIndex >= 0) {
                        val buf = codec.getInputBuffer(inputIndex)
                        if (buf != null) {
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0 || extractor.sampleTime > maxDurationMs * 1000L) {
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
                        while (f < frameCount && pcmFloatChunks.size < maxSamples16k) {
                            if (resamplePhase <= 0.0) {
                                var sum = 0f
                                for (c in 0 until channels) {
                                    sum += shortBuf.get(f * channels + c) / 32768f
                                }
                                pcmFloatChunks.add(sum / channels)
                                resamplePhase += resampleRatio
                            }
                            resamplePhase -= 1.0
                            f++
                            decodedFrames++
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }

            if (pcmFloatChunks.size < targetRate / 2) {
                return@withContext VideoAudioStripResult(
                    null, targetRate, 0L, emptyList(), emptyMap(),
                    "Audio track was too short or empty to analyze.",
                )
            }

            val mono16k = pcmFloatChunks.toFloatArray()
            val totalDurMs = (mono16k.size * 1000L) / targetRate
            writeWavFile(fullWav, mono16k, targetRate)

            onProgress("Detecting speech turns (VAD) & profiling YIN pitch…")
            val rawRanges = detectSpeechSegments(mono16k, targetRate)
            if (rawRanges.isEmpty()) {
                return@withContext VideoAudioStripResult(
                    fullWav, targetRate, totalDurMs, emptyList(), emptyMap(),
                    "Stripped ${totalDurMs / 1000}s of audio, but no clear spoken dialogue segments were detected.",
                )
            }

            // Compute pitch & RMS for every detected speech segment
            data class RawSeg(val startMs: Long, val endMs: Long, val pitch: Float?, val rms: Float, val slice: FloatArray)
            val measured = rawRanges.take(40).mapNotNull { (startSample, endSample) ->
                val slice = mono16k.copyOfRange(startSample, endSample)
                if (slice.size < targetRate / 3) return@mapNotNull null
                val startMs = (startSample * 1000L) / targetRate
                val endMs = (endSample * 1000L) / targetRate
                val rms = computeRms(slice)
                val pitch = pitchProfiler.estimateMedianPitchYin(slice, targetRate)
                RawSeg(startMs, endMs, pitch, rms, slice)
            }

            // Auto-cluster voices into distinct speakers by fundamental frequency (pitch Hz)
            val voicedPitches = measured.mapNotNull { it.pitch }.sorted()
            val pitchThreshold = if (voicedPitches.size >= 4 && (voicedPitches.last() - voicedPitches.first()) > 42f) {
                val p25 = voicedPitches[voicedPitches.size / 4]
                val p75 = voicedPitches[(voicedPitches.size * 3) / 4]
                if ((p75 - p25) > 28f) (p25 + p75) / 2f else null
            } else null

            val segments = mutableListOf<StrippedSpeechSegment>()
            val speakerBuckets = mutableMapOf<String, MutableList<Float>>()

            measured.forEachIndexed { idx, seg ->
                val label = when {
                    pitchThreshold == null -> "Voice 1"
                    seg.pitch == null -> "Voice 1"
                    seg.pitch >= pitchThreshold -> "Voice 2 (High)"
                    else -> "Voice 1 (Low)"
                }
                if (seg.pitch != null) {
                    speakerBuckets.getOrPut(label) { mutableListOf() }.add(seg.pitch)
                }
                val segFile = File(workDir, "seg_${idx}.pcm")
                writeRawPcm16(segFile, seg.slice)
                segments.add(
                    StrippedSpeechSegment(
                        index = idx,
                        startMs = seg.startMs,
                        endMs = seg.endMs,
                        speakerLabel = label,
                        pitchHz = seg.pitch,
                        rmsEnergy = seg.rms,
                        pcm16kFile = segFile,
                    )
                )
            }

            val speakerMedians = speakerBuckets.mapValues { (_, list) ->
                val sorted = list.sorted()
                sorted[sorted.size / 2]
            }

            VideoAudioStripResult(
                fullWavFile = fullWav,
                sampleRate = targetRate,
                totalDurationMs = totalDurMs,
                segments = segments,
                speakerPitchesHz = speakerMedians,
                message = "Stripped ${totalDurMs / 1000}s audio → found ${segments.size} speech segments across ${speakerMedians.size.coerceAtLeast(1)} speaker voice(s).",
            )
        } catch (t: Throwable) {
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

    /**
     * Adaptive energy + silence-hangover Voice Activity Detection (VAD).
     */
    private fun detectSpeechSegments(samples: FloatArray, sampleRate: Int): List<Pair<Int, Int>> {
        val frameSize = sampleRate / 50 // 20 ms
        val frameCount = samples.size / frameSize
        if (frameCount < 10) return emptyList()

        val energies = FloatArray(frameCount)
        for (i in 0 until frameCount) {
            val start = i * frameSize
            var sumSq = 0.0
            for (j in 0 until frameSize) {
                val s = samples[start + j]
                sumSq += s * s
            }
            energies[i] = sqrt(sumSq / frameSize).toFloat()
        }

        val sorted = energies.copyOf().also { it.sort() }
        val noiseFloor = sorted[(sorted.size * 0.2f).toInt().coerceIn(0, sorted.lastIndex)]
        val peak = sorted[(sorted.size * 0.92f).toInt().coerceIn(0, sorted.lastIndex)]
        val threshold = (noiseFloor * 2.4f).coerceAtLeast(0.015f).coerceAtMost((peak * 0.35f).coerceAtLeast(0.02f))

        val ranges = mutableListOf<Pair<Int, Int>>()
        var inSpeech = false
        var speechStart = 0
        var silenceRun = 0
        val maxHangoverFrames = 24 // ~480 ms pause tolerance inside a sentence
        val minSpeechFrames = 20 // >= 400 ms
        val maxSegFrames = 320 // <= 6.4s so TTS & translation feel crisp

        for (i in 0 until frameCount) {
            val active = energies[i] >= threshold
            if (active) {
                if (!inSpeech) {
                    inSpeech = true
                    speechStart = (i - 4).coerceAtLeast(0) // slight pre-roll
                }
                silenceRun = 0
                if (i - speechStart >= maxSegFrames) {
                    ranges.add((speechStart * frameSize) to (i * frameSize))
                    inSpeech = false
                }
            } else if (inSpeech) {
                silenceRun++
                if (silenceRun >= maxHangoverFrames) {
                    val speechEnd = (i - silenceRun + 6).coerceAtMost(frameCount)
                    if (speechEnd - speechStart >= minSpeechFrames) {
                        ranges.add((speechStart * frameSize) to (speechEnd * frameSize))
                    }
                    inSpeech = false
                    silenceRun = 0
                }
            }
        }
        if (inSpeech && frameCount - speechStart >= minSpeechFrames) {
            ranges.add((speechStart * frameSize) to (frameCount * frameSize))
        }
        return ranges
    }

    private fun computeRms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sumSq = 0.0
        for (s in samples) sumSq += s * s
        return sqrt(sumSq / samples.size).toFloat()
    }

    private fun writeRawPcm16(outFile: File, samples: FloatArray) {
        val bytes = ByteArray(samples.size * 2)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val pcm = (s.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            bb.putShort(pcm)
        }
        FileOutputStream(outFile).use { it.write(bytes) }
    }

    private fun writeWavFile(outFile: File, samples: FloatArray, sampleRate: Int) {
        val dataBytes = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // AudioFormat PCM
            putShort(1) // Mono
            putInt(sampleRate)
            putInt(sampleRate * 2) // ByteRate
            putShort(2) // BlockAlign
            putShort(16) // BitsPerSample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes)
        }
        FileOutputStream(outFile).use { out ->
            out.write(header.array())
            val buf = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
            for (s in samples) {
                if (buf.remaining() < 2) {
                    out.write(buf.array(), 0, buf.position())
                    buf.clear()
                }
                buf.putShort((s.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
            if (buf.position() > 0) {
                out.write(buf.array(), 0, buf.position())
            }
        }
    }
}
