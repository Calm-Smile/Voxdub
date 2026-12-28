package com.example.engine.subtitle

object ArabicTextUtils {
    // Arabic Harakat / Tashkeel Unicode marks (fathatan, dammatan, kasratan, fatha, damma, kasra, shadda, sukun, etc.)
    private val HARAKAT_REGEX = Regex("[\\u0610-\\u061A\\u064B-\\u065F\\u0670\\u06D6-\\u06DC\\u06DF-\\u06E4\\u06E7\\u06E8\\u06EA-\\u06ED]")
    private val ARABIC_LETTER_REGEX = Regex("[\\u0621-\\u064A\\u066E-\\u06D3]")
    private val LATIN_LETTER_REGEX = Regex("[A-Za-z]")
    private val ASS_OVERRIDE_REGEX = Regex("\\{[^}]*\\}")
    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val MUSICAL_NOTES_REGEX = Regex("[♪♫♬]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")

    fun containsArabic(text: String): Boolean = ARABIC_LETTER_REGEX.containsMatchIn(text)

    fun containsHarakat(text: String): Boolean = HARAKAT_REGEX.containsMatchIn(text)

    fun isMostlyRtl(text: String): Boolean {
        val arabicCount = ARABIC_LETTER_REGEX.findAll(text).count()
        val latinCount = LATIN_LETTER_REGEX.findAll(text).count()
        return arabicCount > 0 && arabicCount >= latinCount / 2
    }

    fun detectLanguageCode(text: String): String {
        return when {
            isMostlyRtl(text) -> "ar"
            Regex("[\\u3040-\\u30FF\\u3000-\\u303F]").containsMatchIn(text) -> "ja"
            Regex("[\\u4E00-\\u9FFF]").containsMatchIn(text) -> "ja"
            Regex("[\\uAC00-\\uD7AF]").containsMatchIn(text) -> "ko"
            Regex("[\\u0400-\\u04FF]").containsMatchIn(text) -> "ru"
            Regex("[\\u0900-\\u097F]").containsMatchIn(text) -> "hi"
            else -> "en"
        }
    }

    fun stripHarakat(text: String): String = HARAKAT_REGEX.replace(text, "")

    /**
     * Cleans subtitle formatting tags (ASS overrides, HTML styling, bidi control noise)
     * while preserving Arabic harakat/tashkeel verbatim for natural TTS pronunciation.
     */
    fun cleanSubtitleText(raw: String, preserveHarakat: Boolean = true): String {
        var cleaned = raw
            .replace("\\N", " ")
            .replace("\\n", " ")
            .replace("\\h", " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
        cleaned = ASS_OVERRIDE_REGEX.replace(cleaned, "")
        cleaned = HTML_TAG_REGEX.replace(cleaned, "")
        cleaned = MUSICAL_NOTES_REGEX.replace(cleaned, "")
        // Remove invisible directional isolates except standard Arabic joiners
        cleaned = cleaned.replace(Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]"), "")
        if (!preserveHarakat) {
            cleaned = stripHarakat(cleaned)
        }
        return MULTI_SPACE_REGEX.replace(cleaned, " ").trim()
    }

    /** Counts harakat diacritic marks in a string so the UI can show tashkeel richness. */
    fun countHarakatMarks(text: String): Int = HARAKAT_REGEX.findAll(text).count()
}
