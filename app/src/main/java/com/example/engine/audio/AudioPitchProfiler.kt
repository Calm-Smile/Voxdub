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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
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
    val cueSpeakerAssignments: Map<Long, String> = emptyMap(),
    val didRediarize: Boolean = false,
)

/**
 * Offline on-device acoustic speaker profiler using timestamp-accurate PCM decoding
 * and the YIN cumulative mean normalized difference (CMND) pitch estimator.
 * Rejects silence/unvoiced consonants and octave errors across multiple overlapping frames
 * to accurately match each speaker's fundamental frequency (Hz), vocal energy, and cadence.
 */
class AudioPitchProfiler(private val context: Context) {

    suspend fun analyzeVideoCues(
        videoUriString: String,
        cues: List<SubtitleCueEntity>,
        speakers: List<SpeakerProfileEntity>,
        availableVoices: List<TtsVoiceInfo> = emptyList(),
        targetVoiceLanguage: String? = null,
        offlineOnly: Boolean = true,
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
            extractor.setDataSource(context, Uri.parse(videoUriString), null)
            val audioInfo = selectAudioTrack(extractor) ?: return@withContext PitchAnalysisSummary(
                cueResults = emptyList(),
                updatedSpeakers = speakers,
                analyzedCount = 0,
                message = "No audio track found in this video.",
            )

            val srcRate = audioInfo.sampleRate
            val channels = audioInfo.channels
            val targetRate = 16_000
            val resampleRatio = srcRate.toDouble() / targetRate.toDouble()
            var resamplePhase = 0.0

            codec = MediaCodec.createDecoderByType(audioInfo.mime)
            codec.configure(audioInfo.format, null, null, 0)
            codec.start()

            // Single-pass chronological linear scan across EVERY subtitle cue (no flaky keyframe seeks,
            // no 180-cue skipping, constant < 256 KB RAM even for a 2-3 hour movie!).
            val sortedCues = cues.sortedBy { it.startMs }
            val results = mutableListOf<CuePitchResult>()
            val acousticSamples = mutableListOf<VoiceClusterer.Sample>()
            val speakerPitches = mutableMapOf<String, MutableList<Float>>()
            val speakerEnergies = mutableMapOf<String, MutableList<Float>>()
            val speakerCharRates = mutableMapOf<String, MutableList<Float>>()

            val cueBuf = FloatArray(targetRate * 3) // up to 3s per cue
            var cueWritePos = 0
            var cueIdx = 0

            fun finalizeCue(cue: SubtitleCueEntity) {
                if (cueWritePos >= targetRate / 12) {
                    val monoSamples = if (cueWritePos == cueBuf.size) cueBuf else cueBuf.copyOf(cueWritePos)
                    val rms = computeRms(monoSamples)
                    val zcr = computeZcr(monoSamples, 0, monoSamples.size)
                    val brightness = computeSpectralBrightness(monoSamples)
                    val pitchHz = estimateMedianPitchYin(monoSamples, targetRate)
                    results.add(CuePitchResult(cue.id, pitchHz, rms))
                    if (pitchHz != null) {
                        acousticSamples.add(
                            VoiceClusterer.Sample(
                                id = cue.id,
                                startMs = cue.startMs,
                                endMs = cue.endMs,
                                pitchHz = pitchHz,
                                rmsEnergy = rms,
                                zcr = zcr,
                                spectralBrightness = brightness,
                            )
                        )
                        speakerPitches.getOrPut(cue.speakerLabel) { mutableListOf() }.add(pitchHz)
                    }
                    speakerEnergies.getOrPut(cue.speakerLabel) { mutableListOf() }.add(rms)
                    val durationSec = ((cue.endMs - cue.startMs).coerceAtLeast(400L)) / 1000f
                    val cps = cue.text.length / durationSec
                    speakerCharRates.getOrPut(cue.speakerLabel) { mutableListOf() }.add(cps)
                }
                cueWritePos = 0
            }

            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            val lastCueEndUs = sortedCues.last().endMs * 1000L

            while (cueIdx < sortedCues.size) {
                coroutineContext.ensureActive()
                if (!sawInputEos) {
                    val inputIndex = codec.dequeueInputBuffer(10_000L)
                    if (inputIndex >= 0) {
                        val buf = codec.getInputBuffer(inputIndex)
                        if (buf != null) {
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0 || extractor.sampleTime > lastCueEndUs + 500_000L) {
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
                        val basePtsMs = info.presentationTimeUs / 1000.0
                        val msPerFrame = 1000.0 / srcRate.toDouble()
                        var f = 0
                        while (f < frameCount && cueIdx < sortedCues.size) {
                            val curMs = (basePtsMs + f * msPerFrame).toLong()
                            while (cueIdx < sortedCues.size && curMs >= sortedCues[cueIdx].endMs) {
                                finalizeCue(sortedCues[cueIdx])
                                cueIdx++
                            }
                            if (cueIdx >= sortedCues.size) break
                            val activeCue = sortedCues[cueIdx]
                            if (curMs >= activeCue.startMs) {
                                if (resamplePhase <= 0.0) {
                                    if (cueWritePos < cueBuf.size) {
                                        var sum = 0f
                                        for (c in 0 until channels) {
                                            sum += shortBuf.get(f * channels + c) / 32768f
                                        }
                                        cueBuf[cueWritePos++] = sum / channels
                                    }
                                    resamplePhase += resampleRatio
                                }
                                resamplePhase -= 1.0
                            }
                            f++
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        if (cueIdx < sortedCues.size) finalizeCue(sortedCues[cueIdx])
                        break
                    }
                }
            }

            if (results.isEmpty()) {
                return@withContext PitchAnalysisSummary(
                    cueResults = emptyList(),
                    updatedSpeakers = speakers,
                    analyzedCount = 0,
                    message = "Audio frames could not be decoded for pitch profiling.",
                )
            }

            // Compute global energy median so speaker energy is normalized relative to THIS video's mix
            val allEnergies = results.map { it.rmsEnergy }.filter { it > 0.005f }
            val mixMedianEnergy = if (allEnergies.isNotEmpty()) median(allEnergies) else 0.08f
            val voiceLang = targetVoiceLanguage?.takeIf { it.isNotBlank() }
                ?: cues.firstOrNull()?.languageCode
                ?: "en"
            val projectId = speakers.firstOrNull()?.projectId ?: cues.first().projectId
            val energyByCueId = results.associate { it.cueId to it.rmsEnergy }

            // Automatic multi-speaker diarization when >= 80% of cues have generic labels
            // ("Speaker 1", "Speaker 2") so a single stray tag like "Note:" never disables it.
            val mostlyGeneric = VoiceClusterer.hasMostlyGenericCueLabels(cues.map { it.speakerLabel })
            if (mostlyGeneric && acousticSamples.size >= 6) {
                val clustered = VoiceClusterer.cluster(
                    samples = acousticSamples,
                    labelPrefix = "Speaker",
                    maxClusters = 8,
                )
                if (clustered.clusters.size >= 2) {
                    val assignedByCueId = mutableMapOf<Long, String>()
                    // Build sorted anchor list of measured voiced cues for nearest-neighbor fallback
                    val measuredAnchors = sortedCues.mapNotNull { c ->
                        val lbl = clustered.labelBySampleId[c.id] ?: return@mapNotNull null
                        ((c.startMs + c.endMs) / 2L) to lbl
                    }
                    var anchorPtr = 0
                    for (idx in sortedCues.indices) {
                        val c = sortedCues[idx]
                        val direct = clustered.labelBySampleId[c.id]
                        if (direct != null) {
                            assignedByCueId[c.id] = direct
                        } else if (measuredAnchors.isNotEmpty()) {
                            val midMs = (c.startMs + c.endMs) / 2L
                            while (anchorPtr + 1 < measuredAnchors.size &&
                                abs(measuredAnchors[anchorPtr + 1].first - midMs) <= abs(measuredAnchors[anchorPtr].first - midMs)
                            ) {
                                anchorPtr++
                            }
                            assignedByCueId[c.id] = measuredAnchors[anchorPtr].second
                        } else {
                            assignedByCueId[c.id] = clustered.clusters.first().label
                        }
                    }

                    val usedVoiceNames = mutableSetOf<String>()
                    val discoveredSpeakers = clustered.clusters.mapIndexed { idx, cluster ->
                        val memberEnergies = cluster.sampleIds.mapNotNull { energyByCueId[it] }
                        val relEnergy = if (memberEnergies.isNotEmpty() && mixMedianEnergy > 0.001f) {
                            median(memberEnergies) / mixMedianEnergy
                        } else 1.0f
                        val medianPitch = cluster.medianPitchHz
                        val wantsHighVoice = medianPitch >= 175f
                        val matchedVoice = pickVoiceForRegister(availableVoices, voiceLang, wantsHighVoice, usedVoiceNames, offlineOnly)
                        if (matchedVoice != null) usedVoiceNames.add(matchedVoice.name)
                        val voiceBaselineHz = when {
                            matchedVoice?.genderHint == "female" -> 205f
                            matchedVoice?.genderHint == "male" -> 128f
                            wantsHighVoice -> 195f
                            else -> 135f
                        }
                        val rawMult = medianPitch / voiceBaselineHz
                        val naturalMult = (1f + (rawMult - 1f) * 0.55f).coerceIn(0.82f, 1.22f)
                        val rateMult = when {
                            relEnergy > 1.28f -> 1.04f
                            relEnergy < 0.72f -> 0.94f
                            else -> 1.00f
                        }
                        val tone = when {
                            medianPitch < 125f && relEnergy <= 1.05f -> TonePreset.DEEP_CALM
                            medianPitch < 150f -> TonePreset.WARM_NARRATOR
                            medianPitch > 210f && relEnergy > 1.15f -> TonePreset.ENERGETIC
                            medianPitch > 180f -> TonePreset.BRIGHT_CLEAR
                            relEnergy < 0.75f -> TonePreset.SOFT_LOW
                            else -> TonePreset.EXPRESSIVE
                        }
                        SpeakerProfileEntity(
                            projectId = projectId,
                            label = cluster.label,
                            colorHex = com.example.ui.theme.SpeakerColorsHex[idx % com.example.ui.theme.SpeakerColorsHex.size],
                            voiceName = matchedVoice?.name,
                            localeTag = matchedVoice?.localeTag,
                            pitchMultiplier = roundToStep(naturalMult, 0.02f),
                            rateMultiplier = roundToStep(rateMult, 0.02f),
                            tonePreset = tone.name,
                            estimatedPitchHz = medianPitch,
                            cueCount = assignedByCueId.values.count { it == cluster.label },
                        )
                    }

                    return@withContext PitchAnalysisSummary(
                        cueResults = results,
                        updatedSpeakers = discoveredSpeakers,
                        analyzedCount = results.size,
                        message = "Scanned ${results.size}/${cues.size} cues and discovered ${discoveredSpeakers.size} distinct speaker voices offline.",
                        cueSpeakerAssignments = assignedByCueId,
                        didRediarize = true,
                    )
                }
            }

            val usedVoiceNames = mutableSetOf<String>()
            val updatedSpeakers = speakers.mapIndexed { idx, speaker ->
                val rawPitches = speakerPitches[speaker.label].orEmpty()
                val filteredPitches = removeOutliersIqr(rawPitches)
                val energies = speakerEnergies[speaker.label].orEmpty()
                val cpsList = speakerCharRates[speaker.label].orEmpty()

                if (filteredPitches.isEmpty()) {
                    val fallbackVoice = pickVoiceForRegister(availableVoices, voiceLang, idx % 2 == 1, usedVoiceNames, offlineOnly)
                    if (fallbackVoice != null) usedVoiceNames.add(fallbackVoice.name)
                    speaker.copy(
                        voiceName = speaker.voiceName ?: fallbackVoice?.name,
                        localeTag = speaker.localeTag ?: fallbackVoice?.localeTag,
                    )
                } else {
                    val medianPitch = median(filteredPitches)
                    val relEnergy = if (energies.isNotEmpty() && mixMedianEnergy > 0.001f) {
                        median(energies) / mixMedianEnergy
                    } else 1.0f
                    val avgCps = if (cpsList.isNotEmpty()) median(cpsList) else 13.0f

                    val wantsHighVoice = medianPitch >= 175f
                    val matchedVoice = pickVoiceForRegister(availableVoices, voiceLang, wantsHighVoice, usedVoiceNames, offlineOnly)
                    if (matchedVoice != null) usedVoiceNames.add(matchedVoice.name)
                    val voiceBaselineHz = when {
                        matchedVoice?.genderHint == "female" -> 205f
                        matchedVoice?.genderHint == "male" -> 128f
                        wantsHighVoice -> 195f
                        else -> 135f
                    }
                    val rawMult = medianPitch / voiceBaselineHz
                    val naturalMult = (1f + (rawMult - 1f) * 0.55f).coerceIn(0.82f, 1.22f)
                    val baseCadence = when (voiceLang) {
                        "ja" -> 7.2f
                        "ar" -> 11.0f
                        else -> 14.0f
                    }
                    val cadenceRatio = (avgCps / baseCadence).coerceIn(0.88f, 1.18f)
                    val energyNudge = when {
                        relEnergy > 1.28f -> 0.04f
                        relEnergy < 0.72f -> -0.04f
                        else -> 0f
                    }
                    val rateMult = (cadenceRatio + energyNudge).coerceIn(0.85f, 1.22f)

                    val tone = when {
                        medianPitch < 125f && relEnergy <= 1.05f -> TonePreset.DEEP_CALM
                        medianPitch < 150f -> TonePreset.WARM_NARRATOR
                        medianPitch > 210f && relEnergy > 1.15f -> TonePreset.ENERGETIC
                        medianPitch > 180f -> TonePreset.BRIGHT_CLEAR
                        relEnergy < 0.75f -> TonePreset.SOFT_LOW
                        else -> TonePreset.EXPRESSIVE
                    }

                    speaker.copy(
                        estimatedPitchHz = medianPitch,
                        pitchMultiplier = roundToStep(naturalMult, 0.02f),
                        rateMultiplier = roundToStep(rateMult, 0.02f),
                        tonePreset = tone.name,
                        voiceName = matchedVoice?.name ?: speaker.voiceName,
                        localeTag = matchedVoice?.localeTag ?: speaker.localeTag,
                    )
                }
            }

            PitchAnalysisSummary(
                cueResults = results,
                updatedSpeakers = updatedSpeakers,
                analyzedCount = results.size,
                message = "YIN profiled ${results.size} cues across ${updatedSpeakers.count { it.estimatedPitchHz != null }} speakers offline.",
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

    /**
     * Exact timestamp-aligned decoder: seeks just before [startUs], discards frames
     * prior to [startUs], and collects mono float PCM samples up to [endUs].
     */
    internal fun decodeExactWindowPcm(
        extractor: MediaExtractor,
        codec: MediaCodec,
        startUs: Long,
        endUs: Long,
        sampleRate: Int,
        channels: Int,
    ): FloatArray {
        val durationUs = (endUs - startUs).coerceIn(250_000L, 2_200_000L)
        val targetSamples = ((sampleRate * durationUs) / 1_000_000L).toInt().coerceAtMost(sampleRate * 2)
        val collected = FloatArray(targetSamples)
        var writePos = 0

        codec.flush()
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        val info = MediaCodec.BufferInfo()
        var sawInputEos = false
        var iterations = 0
        while (writePos < targetSamples && iterations < 220) {
            iterations++
            if (!sawInputEos) {
                val inputIndex = codec.dequeueInputBuffer(8_000L)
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

            val outputIndex = codec.dequeueOutputBuffer(info, 8_000L)
            if (outputIndex >= 0) {
                val outBuf = codec.getOutputBuffer(outputIndex)
                if (outBuf != null && info.size > 0 && info.presentationTimeUs >= startUs - 50_000L) {
                    val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val frameCount = shortBuf.remaining() / channels
                    // Skip partial leading frames before startUs
                    val skipUs = (startUs - info.presentationTimeUs).coerceAtLeast(0L)
                    val skipFrames = ((skipUs * sampleRate) / 1_000_000L).toInt().coerceAtMost(frameCount)
                    var f = skipFrames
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
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || info.presentationTimeUs >= endUs) {
                    break
                }
            }
        }
        return if (writePos == targetSamples) collected else collected.copyOf(writePos)
    }

    /**
     * Multi-frame YIN fundamental frequency estimator over 75-380 Hz human speech band.
     */
    internal fun estimateMedianPitchYin(samples: FloatArray, sampleRate: Int): Float? {
        val frameSize = (sampleRate * 0.032f).toInt().coerceIn(512, 2048)
        val hop = frameSize / 2
        if (samples.size < frameSize) return null

        val minLag = (sampleRate / 420f).toInt().coerceAtLeast(10)
        val maxLag = (sampleRate / 75f).toInt().coerceAtMost(frameSize / 2 - 1)
        if (maxLag <= minLag + 2) return null

        val framePitches = mutableListOf<Float>()
        val diff = FloatArray(maxLag + 1)
        val cmnd = FloatArray(maxLag + 1)

        var pos = 0
        while (pos + frameSize <= samples.size) {
            val energy = computeFrameRms(samples, pos, frameSize)
            // Voicing energy gate: ignore silence and quiet background hiss
            if (energy > 0.018f) {
                val zcr = computeZcr(samples, pos, frameSize)
                // Unvoiced fricatives (s/f/sh) have very high ZCR (> 0.35); voiced vowels are lower
                if (zcr < 0.30f) {
                    diff[0] = 0f
                    cmnd[0] = 1f
                    var runningSum = 0f
                    for (tau in 1..maxLag) {
                        var sum = 0f
                        val limit = frameSize - tau
                        var j = 0
                        while (j < limit) {
                            val d = samples[pos + j] - samples[pos + j + tau]
                            sum += d * d
                            j++
                        }
                        diff[tau] = sum
                        runningSum += sum
                        cmnd[tau] = if (runningSum > 0.00001f) sum * tau / runningSum else 1f
                    }

                    // YIN absolute threshold (0.16) to avoid octave doubling
                    var foundTau = -1
                    for (tau in minLag until maxLag) {
                        if (cmnd[tau] < 0.16f) {
                            var t = tau
                            while (t + 1 < maxLag && cmnd[t + 1] < cmnd[t]) t++
                            foundTau = t
                            break
                        }
                    }
                    if (foundTau == -1) {
                        // Fallback to global minimum if clearly periodic (< 0.28)
                        var minVal = 1f
                        for (tau in minLag until maxLag) {
                            if (cmnd[tau] < minVal) {
                                minVal = cmnd[tau]
                                foundTau = tau
                            }
                        }
                        if (minVal > 0.28f) foundTau = -1
                    }

                    if (foundTau > 0) {
                        // Parabolic interpolation for sub-sample frequency precision
                        val betterTau = if (foundTau in (minLag + 1) until maxLag) {
                            val s0 = cmnd[foundTau - 1]
                            val s1 = cmnd[foundTau]
                            val s2 = cmnd[foundTau + 1]
                            val denom = 2f * (2f * s1 - s2 - s0)
                            if (abs(denom) > 0.0001f) (foundTau + (s0 - s2) / denom) else foundTau.toFloat()
                        } else foundTau.toFloat()
                        val hz = sampleRate / betterTau
                        if (hz in 75f..420f) framePitches.add(hz)
                    }
                }
            }
            pos += hop
        }

        if (framePitches.size < 2) return null
        val cleaned = removeOutliersIqr(framePitches)
        return if (cleaned.isNotEmpty()) median(cleaned) else median(framePitches)
    }

    private fun pickVoiceForRegister(
        voices: List<TtsVoiceInfo>,
        langCode: String,
        wantsHighVoice: Boolean,
        usedVoiceNames: Set<String> = emptySet(),
        offlineOnly: Boolean = true,
    ): TtsVoiceInfo? {
        val candidates = voices
            .filter { (!offlineOnly || it.isOffline) && it.languageCode.equals(langCode, true) }
            .sortedWith(
                compareByDescending<TtsVoiceInfo> { it.isHighQuality }
                    .thenByDescending { it.quality }
                    .thenBy { it.name }
            )
        if (candidates.isEmpty()) return null
        val unused = candidates.filterNot { it.name in usedVoiceNames }
        val pool = unused.ifEmpty { candidates }
        val desiredGender = if (wantsHighVoice) "female" else "male"
        return pool.firstOrNull { it.genderHint == desiredGender }
            ?: if (wantsHighVoice) pool.firstOrNull() else pool.lastOrNull()
    }

    private fun computeRms(samples: FloatArray): Float = computeFrameRms(samples, 0, samples.size)

    private fun computeFrameRms(samples: FloatArray, offset: Int, length: Int): Float {
        if (length <= 0) return 0f
        var sumSq = 0.0
        val end = (offset + length).coerceAtMost(samples.size)
        for (i in offset until end) {
            val s = samples[i]
            sumSq += s * s
        }
        return sqrt(sumSq / (end - offset).coerceAtLeast(1)).toFloat()
    }

    internal fun computeSpectralBrightness(samples: FloatArray): Float {
        if (samples.size < 2) return 0.35f
        var sumSq = 0.0
        var diffSq = 0.0
        for (i in 1 until samples.size) {
            val s = samples[i]
            val d = s - samples[i - 1]
            sumSq += s * s
            diffSq += d * d
        }
        val rms = sqrt(sumSq / (samples.size - 1)).toFloat()
        if (rms < 0.001f) return 0.35f
        val diffRms = sqrt(diffSq / (samples.size - 1)).toFloat()
        return (diffRms / rms).coerceIn(0f, 2f)
    }

    private fun computeZcr(samples: FloatArray, offset: Int, length: Int): Float {
        val end = (offset + length).coerceAtMost(samples.size)
        if (end - offset < 2) return 0f
        var crossings = 0
        for (i in (offset + 1) until end) {
            if ((samples[i] >= 0f && samples[i - 1] < 0f) || (samples[i] < 0f && samples[i - 1] >= 0f)) {
                crossings++
            }
        }
        return crossings.toFloat() / (end - offset - 1).toFloat()
    }

    private fun removeOutliersIqr(values: List<Float>): List<Float> {
        if (values.size < 4) return values
        val sorted = values.sorted()
        val q1 = sorted[sorted.size / 4]
        val q3 = sorted[(sorted.size * 3) / 4]
        val iqr = (q3 - q1).coerceAtLeast(8f)
        val low = q1 - 1.5f * iqr
        val high = q3 + 1.5f * iqr
        val filtered = sorted.filter { it in low..high }
        return if (filtered.isNotEmpty()) filtered else sorted
    }

    private fun median(values: List<Float>): Float {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2f else sorted[mid]
    }

    private fun roundToStep(value: Float, step: Float): Float =
        ((value / step).toInt() * step)

    internal data class AudioTrackInfo(
        val index: Int,
        val format: MediaFormat,
        val mime: String,
        val sampleRate: Int,
        val channels: Int,
        val durationMs: Long,
    )

    internal fun selectAudioTrack(extractor: MediaExtractor): AudioTrackInfo? {
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                extractor.selectTrack(i)
                val sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                val ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                } else 1
                val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
                return AudioTrackInfo(i, fmt, mime, sr, ch, durUs / 1000L)
            }
        }
        return null
    }
}
