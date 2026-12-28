package com.example

import com.example.engine.subtitle.ArabicTextUtils
import com.example.engine.subtitle.SubtitleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleParserTest {

    @Test
    fun parsesArabicSrtWithHarakatAndSpeakersIntact() {
        val srt = """
            1
            00:00:01,250 --> 00:00:04,750
            الراوي: مَرْحَبًا بِكُمْ فِي فُوكْس دَابْ.

            2
            00:00:05,000 --> 00:00:08,500
            سارة: هَلْ تَدْعَمُ النُّصُوصَ بِالتَّشْكِيلِ؟
        """.trimIndent()

        val track = SubtitleParser.parse(srt, "sample_ar.srt", preserveHarakat = true)

        assertEquals("SRT", track.format)
        assertEquals("ar", track.primaryLanguage)
        assertTrue(track.hasHarakat)
        assertEquals(2, track.cues.size)
        assertEquals(2, track.speakers.size)

        val first = track.cues[0]
        assertEquals(1_250L, first.startMs)
        assertEquals(4_750L, first.endMs)
        assertEquals("الراوي", first.speakerLabel)
        assertTrue(first.isRtl)
        assertTrue(first.hasHarakat)
        assertTrue(first.text.contains("مَرْحَبًا"))

        val second = track.cues[1]
        assertEquals(5_000L, second.startMs)
        assertEquals(8_500L, second.endMs)
        assertEquals("سارة", second.speakerLabel)
    }

    @Test
    fun stripsHarakatOnlyWhenRequested() {
        val withMarks = "مَرْحَبًا بِكُمْ"
        assertTrue(ArabicTextUtils.containsHarakat(withMarks))
        val stripped = ArabicTextUtils.stripHarakat(withMarks)
        assertFalse(ArabicTextUtils.containsHarakat(stripped))
        assertEquals("مرحبا بكم", stripped)
    }

    @Test
    fun parsesVttVoiceTagsAndAssDialogueSpeakers() {
        val vtt = """
            WEBVTT

            00:02.000 --> 00:04.500
            <v Narrator>Welcome to the studio.</v>

            00:05.000 --> 00:08.000
            <v Elena>Let's begin the test.</v>
        """.trimIndent()

        val vttTrack = SubtitleParser.parse(vtt, "test.vtt")
        assertEquals("VTT", vttTrack.format)
        assertEquals(2, vttTrack.cues.size)
        assertEquals("Narrator", vttTrack.cues[0].speakerLabel)
        assertEquals(2_000L, vttTrack.cues[0].startMs)
        assertEquals(4_500L, vttTrack.cues[0].endMs)
        assertEquals("Elena", vttTrack.cues[1].speakerLabel)

        val ass = """
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:10.50,0:00:13.25,Default,Omar,0,0,0,,{\i1}Hello there!{\i0}
        """.trimIndent()

        val assTrack = SubtitleParser.parse(ass, "drama.ass")
        assertEquals("ASS", assTrack.format)
        assertEquals(1, assTrack.cues.size)
        assertEquals("Omar", assTrack.cues[0].speakerLabel)
        assertEquals(10_500L, assTrack.cues[0].startMs)
        assertEquals(13_250L, assTrack.cues[0].endMs)
        assertEquals("Hello there!", assTrack.cues[0].text)
    }

    @Test
    fun splitsDashDialogueTurnsWithProportionalTiming() {
        val srt = """
            1
            00:00:10,000 --> 00:00:14,000
            - Wait a second.
            - I am right behind you.
        """.trimIndent()

        val track = SubtitleParser.parse(srt, "dialogue.srt")
        assertEquals(2, track.cues.size)
        assertEquals(10_000L, track.cues[0].startMs)
        assertEquals(12_000L, track.cues[0].endMs)
        assertEquals(12_000L, track.cues[1].startMs)
        assertEquals(14_000L, track.cues[1].endMs)
        assertEquals("Speaker 1", track.cues[0].speakerLabel)
        assertEquals("Speaker 2", track.cues[1].speakerLabel)
    }

    @Test
    fun navigationRouteItemsAreAllNonNull() {
        val items = com.example.ui.navigation.VoxDubRoute.items
        assertEquals(4, items.size)
        items.forEach { route ->
            assertTrue(route.route.isNotBlank())
            assertTrue(route.label.isNotBlank())
        }
    }

    @Test
    fun detectsJapaneseSubtitlesAndLanguageCode() {
        assertEquals("ja", ArabicTextUtils.detectLanguageCode("おはようございます。"))
        assertEquals("ja", ArabicTextUtils.detectLanguageCode("日本語の字幕テスト"))
        assertEquals("ar", ArabicTextUtils.detectLanguageCode("مَرْحَبًا بِكُمْ"))
        assertEquals("en", ArabicTextUtils.detectLanguageCode("Hello world"))

        val srt = """
            1
            00:00:01,000 --> 00:00:04,000
            ケンジ: こんにちは、元気ですか？
        """.trimIndent()
        val track = SubtitleParser.parse(srt, "anime_ja.srt")
        assertEquals("ja", track.primaryLanguage)
        assertEquals(1, track.cues.size)
        assertEquals("ケンジ", track.cues[0].speakerLabel)
        assertFalse(track.cues[0].isRtl)
    }

    @Test
    fun assignsDistinctVoicesToDifferentSpeakers() {
        val voices = listOf(
            com.example.engine.audio.TtsVoiceInfo("ar-xa-x-ard-local", "Arabic (ARD)", "ar-XA", "ar", true, true, 400, true, "male"),
            com.example.engine.audio.TtsVoiceInfo("ar-xa-x-arc-local", "Arabic (ARC)", "ar-XA", "ar", true, true, 400, true, "female"),
        )
        val speakers = listOf(
            com.example.data.db.SpeakerProfileEntity(projectId = 1, label = "الراوي", colorHex = "#F59E0B", pitchMultiplier = 0.95f, rateMultiplier = 0.97f, tonePreset = "WARM_NARRATOR", cueCount = 2),
            com.example.data.db.SpeakerProfileEntity(projectId = 1, label = "سارة", colorHex = "#14B8A6", pitchMultiplier = 1.09f, rateMultiplier = 1.02f, tonePreset = "BRIGHT_CLEAR", cueCount = 2),
        )
        val assigned = com.example.engine.audio.TtsDubEngine.assignDistinctVoices(speakers, voices, "ar", offlineOnly = true)
        assertEquals("ar-xa-x-ard-local", assigned[0].voiceName)
        assertEquals("ar-xa-x-arc-local", assigned[1].voiceName)
    }
}
