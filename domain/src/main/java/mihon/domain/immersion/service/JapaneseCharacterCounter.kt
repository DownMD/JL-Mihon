package mihon.domain.immersion.service

object JapaneseCharacterCounter {
    fun count(text: String): Int = text.count { ch ->
        ch in '\u3040'..'\u309F' || // Hiragana
            ch in '\u30A0'..'\u30FF' || // Katakana
            ch in '\u4E00'..'\u9FFF' // CJK Unified Ideographs
    }
}
