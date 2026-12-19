package mihon.domain.ocr.service

/**
 * Shared pure-Kotlin furigana formatting and ruby-segment alignment utility.
 * Reused by both AnkiDroid card export and the reader's generated furigana overlay.
 */
object FuriganaFormatter {

    private const val MAX_EXPRESSION_LENGTH = 32
    private const val MAX_READING_LENGTH = 64

    data class RubySegment(
        val text: String,
        val reading: String?,
    )

    private data class ExpressionToken(
        val value: String,
        val hasKanji: Boolean,
    )

    private data class FuriganaParseResult(
        val segments: List<RubySegment>,
        val nextReadingIndex: Int,
    )

    fun formatFurigana(expression: String, reading: String): String {
        val segments = alignRubySegments(expression, reading)
        if (segments.isEmpty() || segments.none { it.reading != null }) {
            return expression
        }
        return buildString {
            segments.forEach { seg ->
                if (seg.reading != null) {
                    append("<ruby>").append(seg.text).append("<rt>").append(seg.reading).append("</rt></ruby>")
                } else {
                    append(seg.text)
                }
            }
        }
    }

    /**
     * Aligns [reading] (kana) to kanji segments in [expression].
     * Uses `(tokenIndex, readingIndex)` memoization and length bounds to prevent
     * exponential backtracking on malformed or irregular inputs.
     */
    fun alignRubySegments(expression: String, reading: String): List<RubySegment> {
        if (reading.isBlank() || reading == expression) {
            return emptyList()
        }
        if (expression.length > MAX_EXPRESSION_LENGTH || reading.length > MAX_READING_LENGTH) {
            return emptyList()
        }

        val tokens = tokenizeExpression(expression)
        if (tokens.none(ExpressionToken::hasKanji)) {
            return emptyList()
        }

        if (tokens.size == 1 && tokens[0].hasKanji) {
            return listOf(RubySegment(text = expression, reading = reading))
        }

        val normalizedReading = reading.normalizeKana()
        val failedStates = HashSet<Int>()
        val result = buildSegments(
            tokens = tokens,
            reading = reading,
            normalizedReading = normalizedReading,
            tokenIndex = 0,
            readingIndex = 0,
            failedStates = failedStates,
        )
        return result?.takeIf { it.nextReadingIndex == reading.length }?.segments ?: emptyList()
    }

    fun isKanjiLike(char: Char): Boolean {
        return char == '々' || Character.UnicodeScript.of(char.code) == Character.UnicodeScript.HAN
    }

    private fun tokenizeExpression(expression: String): List<ExpressionToken> {
        if (expression.isEmpty()) return emptyList()

        val tokens = mutableListOf<ExpressionToken>()
        val current = StringBuilder()
        var currentHasKanji = isKanjiLike(expression[0])

        expression.forEach { char ->
            val hasKanji = isKanjiLike(char)
            if (current.isNotEmpty() && hasKanji != currentHasKanji) {
                tokens += ExpressionToken(current.toString(), currentHasKanji)
                current.clear()
            }
            current.append(char)
            currentHasKanji = hasKanji
        }

        if (current.isNotEmpty()) {
            tokens += ExpressionToken(current.toString(), currentHasKanji)
        }

        return tokens
    }

    private fun buildSegments(
        tokens: List<ExpressionToken>,
        reading: String,
        normalizedReading: String,
        tokenIndex: Int,
        readingIndex: Int,
        failedStates: MutableSet<Int>,
    ): FuriganaParseResult? {
        if (tokenIndex == tokens.size) {
            return if (readingIndex == reading.length) {
                FuriganaParseResult(segments = emptyList(), nextReadingIndex = readingIndex)
            } else {
                null
            }
        }

        val stateKey = (tokenIndex shl 16) or readingIndex
        if (stateKey in failedStates) {
            return null
        }

        val token = tokens[tokenIndex]
        if (!token.hasKanji) {
            val normalizedToken = token.value.normalizeKana()
            if (!normalizedReading.startsWith(normalizedToken, startIndex = readingIndex)) {
                failedStates.add(stateKey)
                return null
            }

            val next = buildSegments(
                tokens = tokens,
                reading = reading,
                normalizedReading = normalizedReading,
                tokenIndex = tokenIndex + 1,
                readingIndex = readingIndex + normalizedToken.length,
                failedStates = failedStates,
            )
            if (next == null) {
                failedStates.add(stateKey)
                return null
            }

            return FuriganaParseResult(
                segments = listOf(RubySegment(text = token.value, reading = null)) + next.segments,
                nextReadingIndex = next.nextReadingIndex,
            )
        }

        val minReadingEnd = readingIndex + 1
        for (candidateEnd in minReadingEnd..reading.length) {
            val rubyReading = reading.substring(readingIndex, candidateEnd)
            val next = buildSegments(
                tokens = tokens,
                reading = reading,
                normalizedReading = normalizedReading,
                tokenIndex = tokenIndex + 1,
                readingIndex = candidateEnd,
                failedStates = failedStates,
            ) ?: continue

            return FuriganaParseResult(
                segments = listOf(RubySegment(text = token.value, reading = rubyReading)) + next.segments,
                nextReadingIndex = next.nextReadingIndex,
            )
        }

        failedStates.add(stateKey)
        return null
    }

    private fun String.normalizeKana(): String {
        return buildString(length) {
            for (char in this@normalizeKana) {
                append(char.toHiragana())
            }
        }
    }

    private fun Char.toHiragana(): Char {
        return when (this) {
            in '\u30A1'..'\u30F6' -> (code - 0x60).toChar()
            else -> this
        }
    }
}
