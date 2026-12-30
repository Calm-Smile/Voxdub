package com.example

import com.example.engine.ocr.ScannedRawCue
import com.example.engine.ocr.VideoSubtitleScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSubtitleScannerTest {

    @Test
    fun mergeScannedSubtitleCues_mergesRepeatedArabicFramesAndPreventsOverlap() {
        val raw = listOf(
            ScannedRawCue(startMs = 0L, endMs = 900L, text = "مرحبا بكم في الحلقة", languageCode = "ar"),
            ScannedRawCue(startMs = 900L, endMs = 1800L, text = "مَرْحَبًا بِكُمْ فِي الْحَلْقَةِ", languageCode = "ar"),
            ScannedRawCue(startMs = 1900L, endMs = 2600L, text = "كيف حالكم اليوم؟", languageCode = "ar"),
            ScannedRawCue(startMs = 2500L, endMs = 3400L, text = "أنا بخير شكراً", languageCode = "ar"),
            ScannedRawCue(startMs = 3500L, endMs = 4200L, text = " ", languageCode = "ar"),
        )

        val merged = VideoSubtitleScanner.mergeScannedSubtitleCues(raw, preserveHarakat = true)

        assertEquals(3, merged.size)
        assertEquals(0L, merged[0].startMs)
        assertEquals(1800L, merged[0].endMs)
        assertTrue(merged[0].isRtl)
        assertTrue(merged[0].hasHarakat)
        assertTrue("Expected non-overlapping cues", merged[1].endMs <= merged[2].startMs - 50L)
        assertEquals("أنا بخير شكراً", merged[2].text)
    }

    @Test
    fun signatureHelpers_detectUniformAndChangedBands() {
        val flat = IntArray(64 * 16) { 20 }
        assertTrue(VideoSubtitleScanner.signatureContrastRange(flat) < 22)

        val frameA = IntArray(64 * 16) { idx -> if (idx % 64 in 10..50 && idx / 64 in 6..10) 220 else 18 }
        val frameASlightlyNoisy = IntArray(frameA.size) { idx -> (frameA[idx] + if (idx % 3 == 0) 4 else -2).coerceIn(0, 255) }
        val frameB = IntArray(64 * 16) { idx -> if (idx % 64 in 4..30 && idx / 64 in 4..12) 235 else 18 }

        assertTrue(VideoSubtitleScanner.signatureContrastRange(frameA) >= 22)
        val sameDiff = VideoSubtitleScanner.compareSignatures(frameA, frameASlightlyNoisy)
        assertTrue(sameDiff.meanAbsDiff < 10.5f)
        assertTrue(sameDiff.changedPixelFraction < 0.09f)

        val changedDiff = VideoSubtitleScanner.compareSignatures(frameA, frameB)
        assertFalse(changedDiff.meanAbsDiff < 10.5f && changedDiff.changedPixelFraction < 0.09f)
    }

    @Test
    fun exportSrt_formatsArabicCuesWithBomAndSanitizesFilename() {
        val cues = listOf(
            com.example.data.db.SubtitleCueEntity(
                projectId = 1L,
                cueIndex = 0,
                startMs = 1_250L,
                endMs = 3_500L,
                text = "مَرْحَبًا بِكُمْ",
                rawText = "مَرْحَبًا بِكُمْ",
                speakerLabel = "Speaker 1",
                languageCode = "ar",
                isRtl = true,
                hasHarakat = true,
            ),
            com.example.data.db.SubtitleCueEntity(
                projectId = 1L,
                cueIndex = 1,
                startMs = 4_000L,
                endMs = 6_050L,
                text = "كيف حالكم؟",
                rawText = "كيف حالكم؟",
                speakerLabel = "Speaker 2",
                languageCode = "ar",
                isRtl = true,
                hasHarakat = false,
            ),
        )
        val srt = com.example.engine.subtitle.SubtitleExporter.toSrt(cues, preserveHarakat = true)
        assertTrue(srt.startsWith("\uFEFF1\r\n00:00:01,250 --> 00:00:03,500\r\nمَرْحَبًا بِكُمْ"))
        assertTrue(srt.contains("2\r\n00:00:04,000 --> 00:00:06,050\r\nكيف حالكم؟"))
        assertEquals(
            "My_Episode_1.srt",
            com.example.engine.subtitle.SubtitleExporter.suggestedFileName("My:Episode*1"),
        )
    }
}
