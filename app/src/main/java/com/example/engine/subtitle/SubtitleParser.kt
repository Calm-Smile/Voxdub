package com.example.engine.subtitle

import com.example.ui.theme.SpeakerColorsHex
import java.nio.charset.Charset
import java.util.Locale

enum class TonePreset(
    val displayName: String,
    val pitchBias: Float,
    val rateBias: Float,
) {
    BALANCED("Balanced", 1.00f, 1.00f),
    DEEP_CALM("Deep & Calm", 0.80f, 0.92f),
    WARM_NARRATOR("Warm Narrator", 0.92f, 0.96f),
    BRIGHT_CLEAR("Bright & Clear", 1.16f, 1.04f),
    ENERGETIC("Energetic", 1.10f, 1.12f),
    SOFT_LOW("Soft & Low", 0.86f, 0.90f),
    EXPRESSIVE("Expressive", 1.06f, 1.02f),
}

data class ParsedCue(
    val cueIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val rawText: String,
    val speakerLabel: String,
    val languageCode: String,
    val isRtl: Boolean,
    val hasHarakat: Boolean,
)

data class ParsedSpeaker(
    val label: String,
    val colorHex: String,
    val pitchMultiplier: Float,
    val rateMultiplier: Float,
    val tonePreset: TonePreset,
    val cueCount: Int,
)

data class ParsedSubtitleTrack(
    val format: String,
    val cues: List<ParsedCue>,
    val speakers: List<ParsedSpeaker>,
    val primaryLanguage: String,
    val hasHarakat: Boolean,
)

object SubtitleParser {
    private val SRT_TIME_REGEX = Regex(
        "(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})"
    )
    private val VTT_SHORT_TIME_REGEX = Regex(
        "(\\d{2}):(\\d{2})[.](\\d{1,3})\\s*-->\\s*(\\d{2}):(\\d{2})[.](\\d{1,3})"
    )
    private val VTT_VOICE_TAG_REGEX = Regex("<v(?:\\.[^\\s>]+)*\\s+([^>]+)>", RegexOption.IGNORE_CASE)
    private val BRACKET_SPEAKER_REGEX = Regex("^\\s*[\\[\\(]([\\p{L}\\p{N}\\s._-]{1,28})[\\]\\)]\\s*[:\\-–—]?\\s*(.+)$")
    private val COLON_SPEAKER_REGEX = Regex("^\\s*([\\p{L}][\\p{L}\\p{N}\\s._'-]{0,24})\\s*:\\s*(.+)$")
    private val SOUND_DESC_REGEX = Regex("^\\s*[\\[\\(][^\\]\\)]+[\\]\\)]\\s*$")

    fun decodeBytes(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        return if (utf8.count { it == '\uFFFD' } > 2) {
            runCatching { String(bytes, Charset.forName("windows-1256")) }.getOrDefault(utf8)
        } else {
            utf8
        }
    }

    fun parse(content: String, fileName: String? = null, preserveHarakat: Boolean = true): ParsedSubtitleTrack {
        val normalized = content.replace("\r\n", "\n").replace("\r", "\n").trimStart('\uFEFF')
        val ext = fileName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
        val format = when {
            ext == "ass" || ext == "ssa" || normalized.contains("[Events]", ignoreCase = true) -> "ASS"
            ext == "vtt" || normalized.startsWith("WEBVTT", ignoreCase = true) -> "VTT"
            else -> "SRT"
        }

        val rawCues = when (format) {
            "ASS" -> parseAss(normalized, preserveHarakat)
            "VTT" -> parseSrtOrVtt(normalized, preserveHarakat)
            else -> parseSrtOrVtt(normalized, preserveHarakat)
        }

        val sortedCues = rawCues
            .filter { it.text.isNotBlank() && it.endMs > it.startMs }
            .sortedBy { it.startMs }
            .mapIndexed { idx, cue -> cue.copy(cueIndex = idx) }

        val speakerCounts = linkedMapOf<String, Int>()
        sortedCues.forEach { cue ->
            speakerCounts[cue.speakerLabel] = (speakerCounts[cue.speakerLabel] ?: 0) + 1
        }

        val defaultPresets = listOf(
            TonePreset.WARM_NARRATOR,
            TonePreset.BRIGHT_CLEAR,
            TonePreset.DEEP_CALM,
            TonePreset.EXPRESSIVE,
            TonePreset.SOFT_LOW,
            TonePreset.ENERGETIC,
        )
        val speakers = speakerCounts.entries
            .sortedByDescending { it.value }
            .mapIndexed { idx, (label, count) ->
                val preset = inferPresetFromLabel(label, defaultPresets[idx % defaultPresets.size])
                ParsedSpeaker(
                    label = label,
                    colorHex = SpeakerColorsHex[idx % SpeakerColorsHex.size],
                    pitchMultiplier = preset.pitchBias,
                    rateMultiplier = preset.rateBias,
                    tonePreset = preset,
                    cueCount = count,
                )
            }

        val combined = sortedCues.joinToString(" ") { it.text }
        val primaryLanguage = ArabicTextUtils.detectLanguageCode(combined)
        val hasHarakat = sortedCues.any { it.hasHarakat }

        return ParsedSubtitleTrack(
            format = format,
            cues = sortedCues,
            speakers = speakers,
            primaryLanguage = primaryLanguage,
            hasHarakat = hasHarakat,
        )
    }

    private fun inferPresetFromLabel(label: String, fallback: TonePreset): TonePreset {
        val lower = label.lowercase(Locale.ROOT)
        return when {
            lower.contains("narrator") || lower.contains("الراوي") || lower.contains("معلق") -> TonePreset.WARM_NARRATOR
            lower.contains("woman") || lower.contains("female") || lower.contains("girl") ||
                lower.contains("she") || lower.contains("mom") || lower.contains("mother") ||
                lower.contains("الأم") || lower.contains("امرأة") || lower.contains("سارة") ||
                lower.contains("ليلى") || lower.contains("نورة") -> TonePreset.BRIGHT_CLEAR
            lower.contains("man") || lower.contains("male") || lower.contains("father") ||
                lower.contains("dad") || lower.contains("king") || lower.contains("الأب") ||
                lower.contains("رجل") || lower.contains("عمر") || lower.contains("أحمد") ||
                lower.contains("خالد") -> TonePreset.DEEP_CALM
            lower.contains("child") || lower.contains("kid") || lower.contains("طفل") -> TonePreset.ENERGETIC
            lower.contains("speaker 1") -> TonePreset.WARM_NARRATOR
            lower.contains("speaker 2") -> TonePreset.BRIGHT_CLEAR
            lower.contains("speaker 3") -> TonePreset.DEEP_CALM
            else -> fallback
        }
    }

    private fun parseSrtOrVtt(content: String, preserveHarakat: Boolean): List<ParsedCue> {
        val blocks = content.split(Regex("\\n\\s*\\n+"))
        val cues = mutableListOf<ParsedCue>()
        var lastSpeaker = "Speaker 1"

        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
            if (lines[0].startsWith("WEBVTT", ignoreCase = true) || lines[0].startsWith("NOTE")) continue

            val timeLineIndex = lines.indexOfFirst {
                SRT_TIME_REGEX.containsMatchIn(it) || VTT_SHORT_TIME_REGEX.containsMatchIn(it)
            }
            if (timeLineIndex == -1) continue

            val timeLine = lines[timeLineIndex]
            val (startMs, endMs) = parseTimestampRange(timeLine) ?: continue
            val textLines = lines.drop(timeLineIndex + 1)
            if (textLines.isEmpty()) continue

            // Handle dialogue dashes ("- First line\n- Second line") as separate speaker turns!
            val dashLines = textLines.filter { it.trimStart().startsWith("-") || it.trimStart().startsWith("–") || it.trimStart().startsWith("—") }
            if (dashLines.size >= 2) {
                val totalDuration = (endMs - startMs).coerceAtLeast(400L)
                val slice = totalDuration / dashLines.size
                dashLines.forEachIndexed { i, dl ->
                    val stripped = dl.trimStart().removePrefix("-").removePrefix("–").removePrefix("—").trim()
                    val speakerLabel = if (i % 2 == 0) "Speaker 1" else "Speaker 2"
                    lastSpeaker = speakerLabel
                    val (extractedSpeaker, finalRaw) = extractSpeaker(stripped, speakerLabel)
                    val clean = ArabicTextUtils.cleanSubtitleText(finalRaw, preserveHarakat)
                    if (clean.isNotBlank() && !SOUND_DESC_REGEX.matches(finalRaw)) {
                        cues.add(
                            buildCue(
                                index = cues.size,
                                startMs = startMs + i * slice,
                                endMs = if (i == dashLines.lastIndex) endMs else startMs + (i + 1) * slice,
                                raw = finalRaw,
                                clean = clean,
                                speaker = extractedSpeaker,
                            )
                        )
                    }
                }
                continue
            }

            val joinedRaw = textLines.joinToString(" ").trim()
            if (SOUND_DESC_REGEX.matches(joinedRaw)) continue

            val (speaker, withoutSpeaker) = extractSpeaker(joinedRaw, lastSpeaker)
            lastSpeaker = speaker
            val clean = ArabicTextUtils.cleanSubtitleText(withoutSpeaker, preserveHarakat)
            if (clean.isBlank()) continue

            cues.add(
                buildCue(
                    index = cues.size,
                    startMs = startMs,
                    endMs = endMs,
                    raw = joinedRaw,
                    clean = clean,
                    speaker = speaker,
                )
            )
        }
        return cues
    }

    private fun parseAss(content: String, preserveHarakat: Boolean): List<ParsedCue> {
        val cues = mutableListOf<ParsedCue>()
        var inEvents = false
        var startIdx = 1
        var endIdx = 2
        var nameIdx = 4
        var textIdx = 9

        for (rawLine in content.lines()) {
            val line = rawLine.trim()
            if (line.equals("[Events]", ignoreCase = true)) {
                inEvents = true
                continue
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                inEvents = false
                continue
            }
            if (!inEvents) continue

            if (line.startsWith("Format:", ignoreCase = true)) {
                val fields = line.substringAfter(':').split(',').map { it.trim().lowercase(Locale.ROOT) }
                startIdx = fields.indexOf("start").takeIf { it >= 0 } ?: 1
                endIdx = fields.indexOf("end").takeIf { it >= 0 } ?: 2
                nameIdx = fields.indexOf("name").takeIf { it >= 0 } ?: fields.indexOf("actor").takeIf { it >= 0 } ?: 4
                textIdx = fields.indexOf("text").takeIf { it >= 0 } ?: 9
                continue
            }
            if (!line.startsWith("Dialogue:", ignoreCase = true)) continue

            val payload = line.substringAfter(':')
            val parts = payload.split(',', limit = textIdx + 1)
            if (parts.size <= textIdx) continue

            val startMs = parseAssTime(parts[startIdx].trim()) ?: continue
            val endMs = parseAssTime(parts[endIdx].trim()) ?: continue
            val speakerName = parts[nameIdx].trim().ifBlank { "Speaker 1" }
            val textField = parts[textIdx].trim()
            val (extractedSpeaker, contentRaw) = extractSpeaker(textField, speakerName)
            val clean = ArabicTextUtils.cleanSubtitleText(contentRaw, preserveHarakat)
            if (clean.isBlank()) continue

            cues.add(
                buildCue(
                    index = cues.size,
                    startMs = startMs,
                    endMs = endMs,
                    raw = textField,
                    clean = clean,
                    speaker = extractedSpeaker,
                )
            )
        }
        return cues
    }

    private fun extractSpeaker(raw: String, defaultSpeaker: String): Pair<String, String> {
        val vttMatch = VTT_VOICE_TAG_REGEX.find(raw)
        if (vttMatch != null) {
            val sp = vttMatch.groupValues[1].trim().ifBlank { defaultSpeaker }
            val text = raw.replace(vttMatch.value, "").replace("</v>", "", ignoreCase = true).trim()
            return sp to text
        }

        val cleanedForTag = raw.replace(Regex("<[^>]+>"), "").trim()
        val bracketMatch = BRACKET_SPEAKER_REGEX.find(cleanedForTag)
        if (bracketMatch != null) {
            val candidate = bracketMatch.groupValues[1].trim()
            val rest = bracketMatch.groupValues[2].trim()
            if (candidate.length in 2..28 && rest.isNotBlank() && !candidate.equals("music", true) && !candidate.equals("sfx", true)) {
                return candidate to rest
            }
        }

        val colonMatch = COLON_SPEAKER_REGEX.find(cleanedForTag)
        if (colonMatch != null) {
            val candidate = colonMatch.groupValues[1].trim()
            val rest = colonMatch.groupValues[2].trim()
            // Avoid mistaking timestamps or URLs as speakers
            if (!candidate.contains("http", true) && candidate.split(" ").size <= 3 && rest.isNotBlank()) {
                return candidate to rest
            }
        }
        return defaultSpeaker to raw
    }

    private fun parseTimestampRange(line: String): Pair<Long, Long>? {
        val full = SRT_TIME_REGEX.find(line)
        if (full != null) {
            val g = full.groupValues
            val start = hmsToMs(g[1].toLong(), g[2].toLong(), g[3].toLong(), padMs(g[4]))
            val end = hmsToMs(g[5].toLong(), g[6].toLong(), g[7].toLong(), padMs(g[8]))
            return start to end
        }
        val short = VTT_SHORT_TIME_REGEX.find(line)
        if (short != null) {
            val g = short.groupValues
            val start = hmsToMs(0L, g[1].toLong(), g[2].toLong(), padMs(g[3]))
            val end = hmsToMs(0L, g[4].toLong(), g[5].toLong(), padMs(g[6]))
            return start to end
        }
        return null
    }

    private fun parseAssTime(value: String): Long? {
        val match = Regex("(\\d+):(\\d{2}):(\\d{2})[.](\\d{1,3})").find(value) ?: return null
        val g = match.groupValues
        val cs = g[4]
        val ms = if (cs.length == 2) cs.toLong() * 10L else padMs(cs)
        return hmsToMs(g[1].toLong(), g[2].toLong(), g[3].toLong(), ms)
    }

    private fun padMs(raw: String): Long = when (raw.length) {
        1 -> raw.toLong() * 100L
        2 -> raw.toLong() * 10L
        else -> raw.take(3).toLong()
    }

    private fun hmsToMs(h: Long, m: Long, s: Long, ms: Long): Long =
        (((h * 60L) + m) * 60L + s) * 1000L + ms

    private fun buildCue(
        index: Int,
        startMs: Long,
        endMs: Long,
        raw: String,
        clean: String,
        speaker: String,
    ): ParsedCue {
        val isRtl = ArabicTextUtils.isMostlyRtl(clean)
        val hasHarakat = ArabicTextUtils.containsHarakat(clean)
        val lang = ArabicTextUtils.detectLanguageCode(clean)
        return ParsedCue(
            cueIndex = index,
            startMs = startMs,
            endMs = endMs,
            text = clean,
            rawText = raw,
            speakerLabel = speaker,
            languageCode = lang,
            isRtl = isRtl,
            hasHarakat = hasHarakat,
        )
    }
}
