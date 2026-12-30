package com.example.engine.subtitle

import com.example.data.db.SubtitleCueEntity
import java.util.Locale

/**
 * Formats timed [SubtitleCueEntity] rows into standards-compliant UTF-8 SRT subtitle files
 * (with optional UTF-8 BOM so external video players display Arabic harakat properly).
 */
object SubtitleExporter {

    fun toSrt(
        cues: List<SubtitleCueEntity>,
        preserveHarakat: Boolean = true,
        includeSpeakerPrefix: Boolean = false,
        includeUtf8Bom: Boolean = true,
    ): String {
        val sorted = cues
            .filter { it.text.isNotBlank() }
            .sortedWith(compareBy<SubtitleCueEntity> { it.startMs }.thenBy { it.cueIndex })

        val body = buildString {
            sorted.forEachIndexed { idx, cue ->
                val start = formatSrtTime(cue.startMs.coerceAtLeast(0L))
                val end = formatSrtTime(cue.endMs.coerceAtLeast(cue.startMs + 250L))
                val rawText = if (preserveHarakat) cue.text else ArabicTextUtils.stripHarakat(cue.text)
                val line = if (
                    includeSpeakerPrefix &&
                    cue.speakerLabel.isNotBlank() &&
                    !cue.speakerLabel.equals("Screen OCR", ignoreCase = true)
                ) {
                    "${cue.speakerLabel}: ${rawText.trim()}"
                } else {
                    rawText.trim()
                }
                append(idx + 1)
                append("\r\n")
                append(start)
                append(" --> ")
                append(end)
                append("\r\n")
                append(line)
                append("\r\n\r\n")
            }
        }
        return if (includeUtf8Bom) "\uFEFF$body" else body
    }

    fun formatSrtTime(timeMs: Long): String {
        val safe = timeMs.coerceAtLeast(0L)
        val hours = safe / 3_600_000L
        val minutes = (safe % 3_600_000L) / 60_000L
        val seconds = (safe % 60_000L) / 1_000L
        val millis = safe % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun suggestedFileName(projectTitle: String): String {
        val sanitized = projectTitle
            .trim()
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .trim('_')
            .take(48)
            .ifBlank { "voxdub_subtitles" }
        return if (sanitized.endsWith(".srt", ignoreCase = true)) sanitized else "$sanitized.srt"
    }
}
