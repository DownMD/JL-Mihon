package mihon.domain.ocr.service

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class FuriganaFormatterTest {

    @Test
    fun `formats mixed kanji and okurigana`() {
        FuriganaFormatter.formatFurigana("食べる", "たべる") shouldBe "<ruby>食<rt>た</rt></ruby>べる"
        FuriganaFormatter.alignRubySegments("食べる", "たべる") shouldBe listOf(
            FuriganaFormatter.RubySegment("食", "た"),
            FuriganaFormatter.RubySegment("べる", null),
        )
    }

    @Test
    fun `formats pure kanji compound`() {
        FuriganaFormatter.formatFurigana("学校", "がっこう") shouldBe "<ruby>学校<rt>がっこう</rt></ruby>"
        FuriganaFormatter.alignRubySegments("学校", "がっこう") shouldBe listOf(
            FuriganaFormatter.RubySegment("学校", "がっこう"),
        )
    }

    @Test
    fun `handles katakana reading matched against hiragana okurigana`() {
        FuriganaFormatter.alignRubySegments("食べる", "タベル") shouldBe listOf(
            FuriganaFormatter.RubySegment("食", "タ"),
            FuriganaFormatter.RubySegment("べる", null),
        )
    }

    @Test
    fun `returns empty segments for kana only or matching reading`() {
        FuriganaFormatter.alignRubySegments("ひらがな", "ひらがな").shouldBeEmpty()
        FuriganaFormatter.alignRubySegments("カメラ", "かめら").shouldBeEmpty()
        FuriganaFormatter.formatFurigana("カメラ", "かめら") shouldBe "カメラ"
    }

    @Test
    fun `terminates quickly on mismatched long expression`() {
        val longExpr = "漢あ漢あ漢あ漢あ漢あ漢あ漢あ"
        val badReading = "かんかんかんかんかんかんかん"
        FuriganaFormatter.alignRubySegments(longExpr, badReading).shouldBeEmpty()
        FuriganaFormatter.formatFurigana(longExpr, badReading) shouldBe longExpr
    }

    @Test
    fun `guards against oversized inputs`() {
        val oversized = "漢".repeat(40)
        FuriganaFormatter.alignRubySegments(oversized, "あ".repeat(70)).shouldBeEmpty()
    }
}
