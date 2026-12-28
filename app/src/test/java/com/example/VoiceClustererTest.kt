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
        // 5 distinct characters: deep bass (95 Hz), baritone (130 Hz), mid/tenor (165 Hz),
        // alto/female (208 Hz), bright/child (268 Hz)
        val groupPitches = listOf(95f, 130f, 165f, 208f, 268f)
        val groupZcrs = listOf(0.05f, 0.08f, 0.11f, 0.14f, 0.18f)

        groupPitches.forEachIndexed { gIdx, basePitch ->
            repeat(12) { i ->
                val jitter = (i % 5 - 2) * 1.5f
                samples.add(
                    VoiceClusterer.Sample(
                        id = id++,
                        startMs = id * 2_000L,
                        endMs = id * 2_000L + 1_500L,
                        pitchHz = basePitch + jitter,
                        rmsEnergy = 0.08f + gIdx * 0.01f,
                        zcr = groupZcrs[gIdx],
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
    fun keepsSingleMonologueSpeakerAsOneCluster() {
        val samples = (1L..20L).map { id ->
            VoiceClusterer.Sample(
                id = id,
                startMs = id * 3_000L,
                endMs = id * 3_000L + 2_000L,
                pitchHz = 132f + (id % 3) * 1.5f,
                zcr = 0.08f,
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
        assertFalse(VoiceClusterer.hasOnlyGenericLabels(listOf("Sarah", "Omar")))
        assertFalse(VoiceClusterer.hasOnlyGenericLabels(listOf("سارة", "عمر")))
    }
}
