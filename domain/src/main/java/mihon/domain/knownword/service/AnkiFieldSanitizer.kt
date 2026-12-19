package mihon.domain.knownword.service

/**
 * Sanitizes raw AnkiDroid `FLDS` note field entries into clean vocabulary strings.
 */
object AnkiFieldSanitizer {
    const val FIELD_SEPARATOR = '\u001F'

    private val RT_RP_REGEX =
        Regex("<(rt|rp)\\b[^>]*>.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HTML_TAG_REGEX = Regex("<[^>]*>")
    private val BRACKET_READING_REGEX = Regex("\\[[^\\]]*]")
    private val CLOZE_REGEX = Regex("\\{\\{c\\d+::([^:}]+)(?:::[^}]*)?}}")
    private val WHITESPACE_REGEX = Regex("\\s+")

    /**
     * Extracts and sanitizes the field at [fieldIndex] from a `\u001F`-delimited AnkiDroid `FLDS` string.
     * Returns `null` if [fieldIndex] is out of bounds or the sanitized text is blank.
     */
    fun extractAndSanitize(rawFields: String, fieldIndex: Int): String? {
        if (fieldIndex < 0 || rawFields.isEmpty()) return null
        val fields = rawFields.split(FIELD_SEPARATOR)
        if (fieldIndex !in fields.indices) return null
        return sanitize(fields[fieldIndex])
    }

    /**
     * Strips furigana ruby readings (`<rt>`, `<rp>`, `[kana]`), HTML tags/entities,
     * and cloze wrappers, returning `null` if blank after normalization.
     */
    fun sanitize(raw: String): String? {
        if (raw.isBlank()) return null

        var text = raw
        text = RT_RP_REGEX.replace(text, "")
        text = HTML_TAG_REGEX.replace(text, "")
        text = CLOZE_REGEX.replace(text) { it.groupValues[1] }
        text = BRACKET_READING_REGEX.replace(text, "")
        text = decodeBasicEntities(text)
        text = WHITESPACE_REGEX.replace(text, "").trim()

        return text.ifBlank { null }
    }

    private fun decodeBasicEntities(input: String): String {
        if ('&' !in input) return input
        return input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }
}
