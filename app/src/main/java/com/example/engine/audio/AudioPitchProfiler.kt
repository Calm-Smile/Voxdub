package com.example.engine.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.example.data.db.SpeakerProfileEntity
import com.example.data.db.SubtitleCueEntity
import com.example.engine.subtitle.TonePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.math.sqrt

data class CuePitchResult(
    val cueId: Long,
    val pitchHz: Float?,
    val rmsEnergy: Float,
)

data class PitchAnalysisSummary(
    val cueResults: List<CuePitchResult>,
    val updatedSpeakers: List<SpeakerProfileEntity>,
    val analyzedCount: Int,
    val message: String,
)

/**
 * Offline on-device acoustic speaker profiler.
 * Decodes short PCM windows from the local video's audio track via MediaExtractor + MediaCodec,
 * estimates fundamental frequency (pitch Hz) via autocorrelation in the human speech band (75-360 Hz),
 * and computes RMS energy to automatically tune each speaker's TTS pitch, rate, and tone preset.
 */
class AudioPitchProfiler(private val context: Context) {

    suspend fun analyzeVideoCues(
        videoUriString: String,
        cues: List<SubtitleCueEntity>,
        speakers: List<SpeakerProfileEntity>,
    ): PitchAnalysisSummary = withContext(Dispatchers.IO) {
        if (videoUriString.isBlank() || cues.isEmpty()) {
            return@withContext PitchAnalysisSummary(
                cueResults = emptyList(),
                updatedSpeakers = speakers,
                analyzedCount = 0,
                message = "Attach a local video and subtitles first to profile speaker pitch.",
            )
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            val uri = Uri.parse(videoUriString)
            extractor.setDataSource(context, uri, null)

            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex == -1 || audioFormat == null) {
                return@withContext PitchAnalysisSummary(
                    cueResults = emptyList(),
                    updatedSpeakers = speakers,
                    analyzedCount = 0,
                    message = "No audio track found in this video.",
                )
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return@withContext PitchAnalysisSummary(
                cueResults = emptyList(),
                updatedSpeakers = speakers,
                analyzedCount = 0,
                message = "Unsupported audio format.",
            )
            val sampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
            val channels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 1

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            // Sample up to 36 cues evenly distributed so analysis completes quickly offline.
            val step = (cues.size / 36).coerceAtLeast(1)
            val sampleCues = cues.filterIndexed { index, _ -> index % step == 0 }
            val results = mutableListOf<CuePitchResult>()
            val speakerPitches = mutableMapOf<String, MutableList<Float>>()
            val speakerEnergies = mutableMapOf<String, MutableList<Float>>()

            for (cue in sampleCues) {
                val windowStartUs = cue.startMs * 1000L
                val windowDurationMs = (cue.endMs - cue.startMs).coerceIn(350L, 1800L)
                val monoSamples = decodeWindowPcm(
                    extractor = extractor,
                    codec = codec,
                    startUs = windowStartUs,
                    durationMs = windowDurationMs,
                    sampleRate = sampleRate,
                    channels = channels,
                )
                if (monoSamples.size < sampleRate / 10) continue

                val rms = computeRms(monoSamples)
                val pitchHz = if (rms > 0.015f) estimatePitchAutocorrelation(monoSamples, sampleRate) else null
                results.add(CuePitchResult(cue.id, pitchHz, rms))
                if (pitchHz != null) {
                    speakerPitches.getOrPut(cue.speakerLabel) { mutableListOf() }.add(pitchHz)
                }
                speakerEnergies.getOrPut(cue.speakerLabel) { mutableListOf() }.add(rms)
            }

            if (results.isEmpty()) {
                return@withContext PitchAnalysisSummary(
                    cueResults = emptyList(),
                    updatedSpeakers = speakers,
                    analyzedCount = 0,
                    message = "Audio frames could not be decoded for pitch profiling.",
                )
            }

            val updatedSpeakers = speakers.map { speaker ->
                val pitches = speakerPitches[speaker.label]
                val energies = speakerEnergies[speaker.label]
                if (pitches.isNullOrEmpty()) {
                    speaker
                } else {
                    val medianPitch = median(pitches)
                    val avgEnergy = energies?.average()?.toFloat() ?: 0.08f
                    // Map fundamental frequency (~150Hz reference) cleanly into TTS pitch multiplier 0.72..1.35
                    val pitchMult = (medianPitch / 155f).coerceIn(0.72f, 1.35f)
                    val rateMult = when {
                        avgEnergy > 0.16f -> 1.08f
                        avgEnergy < 0.045f -> 0.92f
                        else -> 1.00f
                    }
                    val tone = when {
                        medianPitch < 125f && avgEnergy < 0.11f -> TonePreset.DEEP_CALM
                        medianPitch < 145f -> TonePreset.WARM_NARRATOR
                        medianPitch > 210f && avgEnergy > 0.12f -> TonePreset.ENERGETIC
                        medianPitch > 190f -> TonePreset.BRIGHT_CLEAR
                        avgEnergy < 0.055f -> TonePreset.SOFT_LOW
                        else -> TonePreset.EXPRESSIVE
                    }
                    speaker.copy(
                        estimatedPitchHz = medianPitch,
                        pitchMultiplier = (pitchMult * 20f).toInt() / 20f,
                        rateMultiplier = (rateMult * 20f).toInt() / 20f,
                        tonePreset = tone.name,
                    )
                }
            }

            PitchAnalysisSummary(
                cueResults = results,
                updatedSpeakers = updatedSpeakers,
                analyzedCount = results.size,
                message = "Profiled ${results.size} cues across ${updatedSpeakers.count { it.estimatedPitchHz != null }} speakers offline.",
            )
        } catch (t: Throwable) {
            PitchAnalysisSummary(
                cueResults = emptyList(),
                updatedSpeakers = speakers,
                analyzedCount = 0,
                message = "Pitch profiling skipped: ${t.localizedMessage ?: "unreadable audio stream"}",
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun decodeWindowPcm(
        extractor: MediaExtractor,
        codec: MediaCodec,
        startUs: Long,
        durationMs: Long,
        sampleRate: Int,
        channels: Int,
    ): FloatArray {
        val targetSamples = ((sampleRate * durationMs) / 1000L).toInt().coerceAtMost(sampleRate * 2)
        val collected = FloatArray(targetSamples)
        var writePos = 0

        codec.flush()
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

        val info = MediaCodec.BufferInfo()
        var sawInputEos = false
        var iterations = 0
        while (writePos < targetSamples && iterations < 120) {
            iterations++
            if (!sawInputEos) {
                val inputIndex = codec.dequeueInputBuffer(10_000L)
                if (inputIndex >= 0) {
                    val buf = codec.getInputBuffer(inputIndex)
                    if (buf != null) {
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
            }

            val outputIndex = codec.dequeueOutputBuffer(info, 10_000L)
            if (outputIndex >= 0) {
                val outBuf = codec.getOutputBuffer(outputIndex)
                if (outBuf != null && info.size > 0) {
                    val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val frameCount = shortBuf.remaining() / channels
                    var f = 0
                    while (f < frameCount && writePos < targetSamples) {
                        var sum = 0f
                        for (c in 0 until channels) {
                            sum += shortBuf.get(f * channels + c) / 32768f
                        }
                        collected[writePos++] = sum / channels
                        f++
                    }
                }
                codec.releaseOutputBuffer(outputIndex, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }
        return if (writePos == targetSamples) collected else collected.copyOf(writePos)
    }

    private fun computeRms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sumSq = 0.0
        for (s in samples) sumSq += (s * s)
        return sqrt(sumSq / samples.size).toFloat()
    }

    /**
     * Normalized autocorrelation pitch estimator over the human vocal range (75 Hz - 360 Hz).
     */
    private fun estimatePitchAutocorrelation(samples: FloatArray, sampleRate: Int): Float? {
        val frameSize = (sampleRate * 0.04f).toInt().coerceIn(256, 2048)
        if (samples.size < frameSize) return null
        val minLag = (sampleRate / 360f).toInt().coerceAtLeast(10)
        val maxLag = (sampleRate / 75f).toInt().coerceAtMost(frameSize / 2)

        // Take middle high-energy frame to avoid leading silence
        val offset = ((samples.size - frameSize) / 2).coerceAtLeast(0)
        var bestLag = -1
        var bestCorr = 0.0f
        var energy = 0.0
        for (i in 0 until frameSize) {
            val v = samples[offset + i]
            energy += v * v
        }
        if (energy < 0.05) return null

        for (lag in minLag..maxLag) {
            var corr = 0.0
            var norm = 0.0
            val limit = frameSize - lag
            var i = 0
            while (i < limit) {
                val a = samples[offset + i]
                val b = samples[offset + i + lag]
                corr += a * b
                norm += b * b
                i++
            }
            val normalized = if (norm > 0.0001) (corr / sqrt(energy * norm)).toFloat() else 0f
            if (normalized > bestCorr) {
                bestCorr = normalized
                bestLag = lag
            }
        }
        return if (bestLag > 0 && bestCorr > 0.42f) sampleRate.toFloat() / bestLag.toFloat() else null
    }

    private fun median(values: List<Float>): Float {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2f else sorted[mid]
    }
}
