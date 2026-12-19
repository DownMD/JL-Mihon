package mihon.domain.grammar.service

import mihon.domain.grammar.model.GrammarExplanationContext
import mihon.domain.ocr.model.OcrBoundingBox
import mihon.domain.ocr.model.OcrPageResult
import mihon.domain.ocr.model.OcrRegion
import mihon.domain.ocr.model.flattenOcrTextForQuery
import kotlin.math.abs

object JapaneseGrammarContextBuilder {
    const val MAX_NEIGHBORS = 2
    const val MAX_TARGET_CHARS = 500
    const val MAX_NEIGHBOR_CHARS = 300

    fun build(
        targetText: String,
        pageResult: OcrPageResult? = null,
        targetRegionOrder: Int? = null,
        targetBoundingBox: OcrBoundingBox? = null,
    ): GrammarExplanationContext {
        val cleanedTarget = flattenOcrTextForQuery(targetText).take(MAX_TARGET_CHARS)
        if (pageResult == null || pageResult.regions.size <= 1) {
            return GrammarExplanationContext(targetText = cleanedTarget)
        }

        val regions = pageResult.regions.filter { it.text.isNotBlank() }
        if (regions.size <= 1) {
            return GrammarExplanationContext(targetText = cleanedTarget)
        }

        val targetRegion = findTargetRegion(
            regions = regions,
            cleanedTarget = cleanedTarget,
            targetRegionOrder = targetRegionOrder,
            targetBoundingBox = targetBoundingBox,
        ) ?: return GrammarExplanationContext(targetText = cleanedTarget)

        val candidates = regions.filter { it !== targetRegion && it.order != targetRegion.order }
        if (candidates.isEmpty()) {
            return GrammarExplanationContext(targetText = cleanedTarget)
        }

        val neighbors = if (targetRegion.boundingBox.isValid() && candidates.all { it.boundingBox.isValid() }) {
            val targetCx = centerX(targetRegion.boundingBox)
            val targetCy = centerY(targetRegion.boundingBox)
            candidates
                .sortedWith(
                    compareBy<OcrRegion> { candidate ->
                        val dx = centerX(candidate.boundingBox) - targetCx
                        val dy = centerY(candidate.boundingBox) - targetCy
                        dx * dx + dy * dy
                    }.thenBy { abs(it.order - targetRegion.order) },
                )
                .take(MAX_NEIGHBORS)
        } else {
            candidates
                .sortedBy { abs(it.order - targetRegion.order) }
                .take(MAX_NEIGHBORS)
        }
            .sortedBy { it.order }
            .map { flattenOcrTextForQuery(it.text).take(MAX_NEIGHBOR_CHARS) }
            .filter { it.isNotBlank() }

        return GrammarExplanationContext(
            targetText = cleanedTarget,
            neighborTexts = neighbors,
        )
    }

    private fun findTargetRegion(
        regions: List<OcrRegion>,
        cleanedTarget: String,
        targetRegionOrder: Int?,
        targetBoundingBox: OcrBoundingBox?,
    ): OcrRegion? {
        if (targetRegionOrder != null) {
            regions.firstOrNull { it.order == targetRegionOrder }?.let { return it }
        }
        if (targetBoundingBox != null && targetBoundingBox.isValid()) {
            val targetCx = centerX(targetBoundingBox)
            val targetCy = centerY(targetBoundingBox)
            regions
                .filter { it.boundingBox.isValid() }
                .minByOrNull { region ->
                    val dx = centerX(region.boundingBox) - targetCx
                    val dy = centerY(region.boundingBox) - targetCy
                    dx * dx + dy * dy
                }
                ?.let { return it }
        }
        return regions.firstOrNull {
            val normalized = flattenOcrTextForQuery(it.text)
            normalized == cleanedTarget || normalized.contains(cleanedTarget) || cleanedTarget.contains(normalized)
        }
    }

    private fun centerX(box: OcrBoundingBox): Float = (box.left + box.right) / 2f
    private fun centerY(box: OcrBoundingBox): Float = (box.top + box.bottom) / 2f
}
