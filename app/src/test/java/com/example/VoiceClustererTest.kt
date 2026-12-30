package com.example

import com.example.engine.audio.VoiceClusterer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceClustererTest {

    @Test
    fun discoversMultipleSpeakersAcrossMoviePitchRanges() {
        val samples = mutableListOf<VoiceClusterer.Sample>()
        var id = 1L
        // 5 distinct characters with realistic movie intonation jitter
        val groupPitches = listOf(96f, 128f, 160f, 204f, 260f)
        val groupZcrs = listOf(0.05f, 0.08f, 0.11f, 0.14f, 0.18f)
        val groupBrights = listOf(0.18f, 0.28f, 0.40f, 0.56f, 0.72f)

        groupPitches.forEachIndexed { gIdx, basePitch ->
            repeat(14) { i ->
                val jitter = (i % 5 - 2) * 3.5f
                samples.add(
                    VoiceClusterer.Sample(
                        id = id++,
                        startMs = id * 2_000L,
                        endMs = id * 2_000L + 1_500L,
                        pitchHz = basePitch + jitter,
                        rmsEnergy = 0.08f + gIdx * 0.01f,
                        zcr = groupZcrs[gIdx],
                        spectralBrightness = groupBrights[gIdx] + (i % 3 - 1) * 0.02f,
                    )
                )
            }
        }

        val result = VoiceClusterer.cluster(samples, labelPrefix = "Speaker", maxClusters = 8)
        assertTrue(
            "Expected at least 4 distinct speaker clusters for 5 distinct voices, got ${result.clusters.size}",
            result.clusters.size >= 4
        )
        assertEquals(samples.size, result.labelBySampleId.size)

        // Clusters must be ordered from lowest median pitch to highest
        val medians = result.clusters.map { it.medianPitchHz }
        assertEquals(medians.sorted(), medians)
    }

    @Test
    fun separatesSamePitchActorsBySpectralBrightnessTimbre() {
        val samples = mutableListOf<VoiceClusterer.Sample>()
        var id = 1L
        // Two male actors with almost identical fundamental pitch (~132 Hz) but distinct timbre
        repeat(15) { i ->
            samples.add(
                VoiceClusterer.Sample(
                    id = id++,
                    startMs = id * 2_000L,
                    endMs = id * 2_000L + 1_500L,
                    pitchHz = 132f + (i % 3 - 1) * 2f,
                    zcr = 0.06f,
                    spectralBrightness = 0.16f + (i % 3 - 1) * 0.01f,
                )
            )
            samples.add(
                VoiceClusterer.Sample(
                    id = id++,
                    startMs = id * 2_000L,
                    endMs = id * 2_000L + 1_500L,
                    pitchHz = 134f + (i % 3 - 1) * 2f,
                    zcr = 0.19f,
                    spectralBrightness = 0.78f + (i % 3 - 1) * 0.01f,
                )
            )
        }
        val result = VoiceClusterer.cluster(samples, labelPrefix = "Speaker", maxClusters = 8)
        assertTrue(
            "Expected timbre-separated speakers (>= 2 clusters), got ${result.clusters.size}",
            result.clusters.size >= 2
        )
    }

    @Test
    fun keepsSingleMonologueSpeakerAsOneCluster() {
        val samples = (1L..20L).map { id ->
            VoiceClusterer.Sample(
                id = id,
                startMs = id * 3_000L,
                endMs = id * 3_000L + 2_000L,
                pitchHz = 132f + (id % 3) * 1.5f,
                zcr = 0.08f,
                spectralBrightness = 0.32f,
            )
        }
        val result = VoiceClusterer.cluster(samples, labelPrefix = "Voice", maxClusters = 8)
        assertEquals(1, result.clusters.size)
        assertEquals(20, result.assignmentBySampleId.size)
    }

    @Test
    fun identifiesGenericVsNamedSpeakerLabels() {
        assertTrue(VoiceClusterer.hasOnlyGenericLabels(listOf("Speaker 1", "Speaker 2")))
        assertTrue(VoiceClusterer.hasOnlyGenericLabels(listOf("Voice 1 (Low)", "Voice 2 (High)")))
        assertTrue(VoiceClusterer.hasOnlyGenericLabels(listOf("Screen OCR")))
        assertTrue(VoiceClusterer.hasMostlyGenericCueLabels(List(10) { "Screen OCR" }))
        assertFalse(VoiceClusterer.hasOnlyGenericLabels(listOf("Sarah", "Omar")))
        assertFalse(VoiceClusterer.hasOnlyGenericLabels(listOf("سارة", "عمر")))

        // One stray tag ("Note") in 20 cues must NOT disable auto-diarization
        val mostlyGeneric = List(19) { if (it % 2 == 0) "Speaker 1" else "Speaker 2" } + listOf("Note")
        assertTrue(VoiceClusterer.hasMostlyGenericCueLabels(mostlyGeneric))
        assertFalse(VoiceClusterer.hasMostlyGenericCueLabels(listOf("Sarah", "Omar", "John", "Speaker 1")))
    }
}
