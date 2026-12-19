package mihon.domain.knownword

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import mihon.domain.knownword.service.AnkiFieldSanitizer
import org.junit.jupiter.api.Test

class AnkiFieldSanitizerTest {

    @Test
    fun `extracts target field from unit separator delimited FLDS`() {
        val flds = listOf("食べる", "たべる", "to eat").joinToString(AnkiFieldSanitizer.FIELD_SEPARATOR.toString())
        AnkiFieldSanitizer.extractAndSanitize(flds, 0) shouldBe "食べる"
        AnkiFieldSanitizer.extractAndSanitize(flds, 1) shouldBe "たべる"
        AnkiFieldSanitizer.extractAndSanitize(flds, 5).shouldBeNull()
        AnkiFieldSanitizer.extractAndSanitize(flds, -1).shouldBeNull()
    }

    @Test
    fun `strips ruby rt and rp tags leaving base kanji`() {
        val raw = "<ruby>食<rp>(</rp><rt>た</rt><rp>)</rp></ruby>べる"
        AnkiFieldSanitizer.sanitize(raw) shouldBe "食べる"
    }

    @Test
    fun `strips bracket furigana notation`() {
        val raw = "食[た]べる 飲[の]む"
        AnkiFieldSanitizer.sanitize(raw) shouldBe "食べる飲む"
    }

    @Test
    fun `unwraps cloze deletions`() {
        val raw = "{{c1::食べる::verb}}"
        AnkiFieldSanitizer.sanitize(raw) shouldBe "食べる"
        AnkiFieldSanitizer.sanitize("{{c2::学校}}") shouldBe "学校"
    }

    @Test
    fun `strips html tags and decodes basic entities`() {
        val raw = "<b>犬</b>&nbsp;<span>&amp;</span>&quot;猫&quot;&#39;"
        AnkiFieldSanitizer.sanitize(raw) shouldBe "犬&\"猫\"'"
    }

    @Test
    fun `returns null for blank or markup only inputs`() {
        AnkiFieldSanitizer.sanitize("   ").shouldBeNull()
        AnkiFieldSanitizer.sanitize("<div><br></div>").shouldBeNull()
        AnkiFieldSanitizer.sanitize("&nbsp;").shouldBeNull()
    }
}
