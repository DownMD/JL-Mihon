package mihon.domain.immersion.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class JapaneseCharacterCounterTest {

    @Test
    fun `counts hiragana katakana and cjk unified ideographs`() {
        // ひらがな(4) + カタカナ(4) + 漢字(2) = 10
        assertEquals(10, JapaneseCharacterCounter.count("ひらがなカタカナ漢字"))
    }

    @Test
    fun `ignores ascii digits punctuation whitespace and emoji`() {
        assertEquals(0, JapaneseCharacterCounter.count("Hello, World! 12345 ...「」。！？😀"))
        // 今日(2) + は(1) + マンガ(3) + を(1) + 読(1) + む(1) = 9
        assertEquals(9, JapaneseCharacterCounter.count("今日は マンガ を読む! (Ch. 1)"))
    }

    @Test
    fun `empty string returns zero`() {
        assertEquals(0, JapaneseCharacterCounter.count(""))
    }
}
