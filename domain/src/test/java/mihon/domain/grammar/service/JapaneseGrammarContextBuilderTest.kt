package mihon.domain.grammar.service

import mihon.domain.ocr.model.OcrBoundingBox
import mihon.domain.ocr.model.OcrModel
import mihon.domain.ocr.model.OcrPageResult
import mihon.domain.ocr.model.OcrRegion
import mihon.domain.ocr.model.OcrTextOrientation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JapaneseGrammarContextBuilderTest {

    private fun region(order: Int, text: String, left: Float, top: Float, right: Float, bottom: Float) =
        OcrRegion(
            order = order,
            text = text,
            boundingBox = OcrBoundingBox(left, top, right, bottom),
            textOrientation = OcrTextOrientation.Vertical,
        )

    private fun page(regions: List<OcrRegion>) = OcrPageResult(
        chapterId = 1L,
        pageIndex = 0,
        ocrModel = OcrModel.FAST,
        imageWidth = 1000,
        imageHeight = 1400,
        regions = regions,
    )

    @Test
    fun `returns target only when page result is null or single region`() {
        val nullCtx = JapaneseGrammarContextBuilder.build("行くぜ")
        assertEquals("行くぜ", nullCtx.targetText)
        assertTrue(nullCtx.neighborTexts.isEmpty())

        val singleCtx = JapaneseGrammarContextBuilder.build(
            targetText = "行くぜ",
            pageResult = page(listOf(region(0, "行くぜ", 0.1f, 0.1f, 0.2f, 0.2f))),
            targetRegionOrder = 0,
        )
        assertTrue(singleCtx.neighborTexts.isEmpty())
    }

    @Test
    fun `selects 2 spatially nearest neighbors and sorts them by region order`() {
        val target = region(2, "じゃね", 0.5f, 0.5f, 0.6f, 0.6f)
        val nearBefore = region(1, "また明日", 0.45f, 0.45f, 0.55f, 0.55f)
        val nearAfter = region(3, "バイバイ", 0.55f, 0.55f, 0.65f, 0.65f)
        val far = region(0, "関係ないセリフ", 0.0f, 0.0f, 0.05f, 0.05f)

        val ctx = JapaneseGrammarContextBuilder.build(
            targetText = "じゃね",
            pageResult = page(listOf(far, nearAfter, target, nearBefore)),
            targetRegionOrder = 2,
        )

        assertEquals(listOf("また明日", "バイバイ"), ctx.neighborTexts)
    }

    @Test
    fun `falls back to region order when bounding boxes are invalid`() {
        val r0 = region(0, "ゼロ", 0f, 0f, 0f, 0f)
        val r1 = region(1, "イチ", 0f, 0f, 0f, 0f)
        val r2 = region(2, "ニ", 0f, 0f, 0f, 0f)
        val r5 = region(5, "ゴ", 0f, 0f, 0f, 0f)

        val ctx = JapaneseGrammarContextBuilder.build(
            targetText = "ニ",
            pageResult = page(listOf(r0, r1, r2, r5)),
            targetRegionOrder = 2,
        )

        assertEquals(listOf("ゼロ", "イチ"), ctx.neighborTexts)
    }

    @Test
    fun `caps target and neighbor lengths`() {
        val longTarget = "あ".repeat(800)
        val longNeighbor = "い".repeat(500)
        val ctx = JapaneseGrammarContextBuilder.build(
            targetText = longTarget,
            pageResult = page(
                listOf(
                    region(0, longNeighbor, 0.1f, 0.1f, 0.2f, 0.2f),
                    region(1, longTarget, 0.1f, 0.25f, 0.2f, 0.35f),
                ),
            ),
            targetRegionOrder = 1,
        )

        assertEquals(JapaneseGrammarContextBuilder.MAX_TARGET_CHARS, ctx.targetText.length)
        assertEquals(JapaneseGrammarContextBuilder.MAX_NEIGHBOR_CHARS, ctx.neighborTexts.single().length)
    }
}
