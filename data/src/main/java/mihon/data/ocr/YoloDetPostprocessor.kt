package mihon.data.ocr

import mihon.domain.ocr.model.OcrBoundingBox
import mihon.domain.ocr.model.OcrTextOrientation
import kotlin.math.roundToInt

internal object YoloDetPostprocessor {

    internal enum class OutputLayout {
        NMS_BAKED_XYXY,
        RAW_TRANSPOSED_XYWH,
    }

    internal data class LetterboxMapping(
        val scale: Float,
        val padX: Float,
        val padY: Float,
        val originalWidth: Int,
        val originalHeight: Int,
    )

    internal data class YoloDetConfig(
        val inputSize: Int = 640,
        val coordinatesNormalized: Boolean = true,
        val confidenceThreshold: Float = 0.25f,
        val nmsIouThreshold: Float = 0.45f,
        val containmentThreshold: Float = 0.90f,
        val minAreaRatio: Float = 0.0005f,
        val minSidePixels: Int = 8,
        val boxPaddingRatio: Float = 0.02f,
        val maxDetections: Int = 100,
        val targetClassIds: Set<Int>? = null,
        val signatureName: String? = null,
        val inputTensorName: String? = null,
        val outputTensorName: String? = null,
        val outputShape: IntArray? = null,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as YoloDetConfig

            if (inputSize != other.inputSize) return false
            if (coordinatesNormalized != other.coordinatesNormalized) return false
            if (confidenceThreshold != other.confidenceThreshold) return false
            if (nmsIouThreshold != other.nmsIouThreshold) return false
            if (containmentThreshold != other.containmentThreshold) return false
            if (minAreaRatio != other.minAreaRatio) return false
            if (minSidePixels != other.minSidePixels) return false
            if (boxPaddingRatio != other.boxPaddingRatio) return false
            if (maxDetections != other.maxDetections) return false
            if (targetClassIds != other.targetClassIds) return false
            if (signatureName != other.signatureName) return false
            if (inputTensorName != other.inputTensorName) return false
            if (outputTensorName != other.outputTensorName) return false
            if (outputShape != null) {
                if (other.outputShape == null || !outputShape.contentEquals(other.outputShape)) return false
            } else if (other.outputShape != null) {
                return false
            }

            return true
        }

        override fun hashCode(): Int {
            var result = inputSize
            result = 31 * result + coordinatesNormalized.hashCode()
            result = 31 * result + confidenceThreshold.hashCode()
            result = 31 * result + nmsIouThreshold.hashCode()
            result = 31 * result + containmentThreshold.hashCode()
            result = 31 * result + minAreaRatio.hashCode()
            result = 31 * result + minSidePixels
            result = 31 * result + boxPaddingRatio.hashCode()
            result = 31 * result + maxDetections
            result = 31 * result + (targetClassIds?.hashCode() ?: 0)
            result = 31 * result + (signatureName?.hashCode() ?: 0)
            result = 31 * result + (inputTensorName?.hashCode() ?: 0)
            result = 31 * result + (outputTensorName?.hashCode() ?: 0)
            result = 31 * result + (outputShape?.contentHashCode() ?: 0)
            return result
        }
    }

    private data class Candidate(
        val box: OcrBoundingBox,
        val confidence: Float,
    )

    internal fun resolveLayout(outputShape: IntArray): OutputLayout {
        require(outputShape.size == 3 && outputShape[0] == 1 && outputShape[1] > 0 && outputShape[2] > 0) {
            "Unsupported YOLO output tensor shape: ${outputShape.contentToString()}"
        }

        val dim1 = outputShape[1]
        val dim2 = outputShape[2]

        return when {
            dim2 == 6 -> OutputLayout.NMS_BAKED_XYXY
            dim1 >= 5 && dim2 > dim1 -> OutputLayout.RAW_TRANSPOSED_XYWH
            else -> throw IllegalArgumentException(
                "Unsupported YOLO output tensor shape: ${outputShape.contentToString()}",
            )
        }
    }

    internal fun decodeAndFilter(
        rawOutput: FloatArray,
        outputShape: IntArray,
        mapping: LetterboxMapping,
        config: YoloDetConfig = YoloDetConfig(),
    ): List<OcrBoundingBox> {
        val layout = resolveLayout(outputShape)
        val expectedSize = outputShape[0] * outputShape[1] * outputShape[2]
        require(rawOutput.size == expectedSize) {
            "Output buffer size ${rawOutput.size} does not match shape ${outputShape.contentToString()} (expected $expectedSize)"
        }
        require(mapping.scale > 0f && mapping.originalWidth > 0 && mapping.originalHeight > 0) {
            "Invalid LetterboxMapping: $mapping"
        }

        val candidates = when (layout) {
            OutputLayout.NMS_BAKED_XYXY -> decodeNmsBaked(rawOutput, outputShape[1], mapping, config)
            OutputLayout.RAW_TRANSPOSED_XYWH -> decodeRawTransposed(
                rawOutput,
                outputShape[1],
                outputShape[2],
                mapping,
                config,
            )
        }

        if (candidates.isEmpty()) {
            return emptyList()
        }

        val sorted = candidates.sortedByDescending(Candidate::confidence)
        val kept = mutableListOf<Candidate>()

        for (candidate in sorted) {
            if (kept.size >= config.maxDetections) {
                break
            }
            val suppressed = kept.any { existing ->
                intersectionOverUnion(existing.box, candidate.box) > config.nmsIouThreshold ||
                    containmentRatio(outer = existing.box, inner = candidate.box) >= config.containmentThreshold
            }
            if (!suppressed) {
                kept += candidate
            }
        }

        return kept.map { expandAndClamp(it.box, config.boxPaddingRatio) }
    }

    internal fun inferOrientation(
        box: OcrBoundingBox,
        imageWidth: Int,
        imageHeight: Int,
        verticalAspectThreshold: Float = 1.15f,
    ): OcrTextOrientation {
        val pixelW = box.width * imageWidth
        val pixelH = box.height * imageHeight
        return if (pixelH > pixelW * verticalAspectThreshold) {
            OcrTextOrientation.Vertical
        } else {
            OcrTextOrientation.Horizontal
        }
    }

    private fun decodeNmsBaked(
        values: FloatArray,
        detectionCount: Int,
        mapping: LetterboxMapping,
        config: YoloDetConfig,
    ): List<Candidate> {
        val coordScale = if (config.coordinatesNormalized) config.inputSize.toFloat() else 1f
        val results = mutableListOf<Candidate>()

        for (index in 0 until detectionCount) {
            val offset = index * 6
            val x0 = values[offset]
            val y0 = values[offset + 1]
            val x1 = values[offset + 2]
            val y1 = values[offset + 3]
            val confidence = values[offset + 4]
            val classRaw = values[offset + 5]

            if (!x0.isFinite() || !y0.isFinite() || !x1.isFinite() || !y1.isFinite()) continue
            if (!confidence.isFinite() || !classRaw.isFinite()) continue
            if (confidence < config.confidenceThreshold) continue

            val classId = classRaw.roundToInt()
            if (config.targetClassIds != null && classId !in config.targetClassIds) continue

            val box = unpadAndValidate(
                modelLeft = x0 * coordScale,
                modelTop = y0 * coordScale,
                modelRight = x1 * coordScale,
                modelBottom = y1 * coordScale,
                mapping = mapping,
                config = config,
            ) ?: continue

            results += Candidate(box = box, confidence = confidence)
        }

        return results
    }

    private fun decodeRawTransposed(
        values: FloatArray,
        channels: Int,
        numAnchors: Int,
        mapping: LetterboxMapping,
        config: YoloDetConfig,
    ): List<Candidate> {
        val coordScale = if (config.coordinatesNormalized) config.inputSize.toFloat() else 1f
        val numClasses = channels - 4
        val results = mutableListOf<Candidate>()

        for (anchor in 0 until numAnchors) {
            var bestClass = -1
            var bestScore = Float.NEGATIVE_INFINITY
            for (c in 0 until numClasses) {
                val score = values[(4 + c) * numAnchors + anchor]
                if (score.isFinite() && score > bestScore) {
                    bestScore = score
                    bestClass = c
                }
            }

            if (bestClass < 0 || bestScore < config.confidenceThreshold) continue
            if (config.targetClassIds != null && bestClass !in config.targetClassIds) continue

            val cx = values[anchor]
            val cy = values[numAnchors + anchor]
            val w = values[2 * numAnchors + anchor]
            val h = values[3 * numAnchors + anchor]

            if (!cx.isFinite() || !cy.isFinite() || !w.isFinite() || !h.isFinite()) continue
            if (w <= 0f || h <= 0f) continue

            val halfW = (w * coordScale) / 2f
            val halfH = (h * coordScale) / 2f
            val scaledCx = cx * coordScale
            val scaledCy = cy * coordScale

            val box = unpadAndValidate(
                modelLeft = scaledCx - halfW,
                modelTop = scaledCy - halfH,
                modelRight = scaledCx + halfW,
                modelBottom = scaledCy + halfH,
                mapping = mapping,
                config = config,
            ) ?: continue

            results += Candidate(box = box, confidence = bestScore)
        }

        return results
    }

    private fun unpadAndValidate(
        modelLeft: Float,
        modelTop: Float,
        modelRight: Float,
        modelBottom: Float,
        mapping: LetterboxMapping,
        config: YoloDetConfig,
    ): OcrBoundingBox? {
        val normLeft = ((modelLeft - mapping.padX) / mapping.scale / mapping.originalWidth).coerceIn(0f, 1f)
        val normTop = ((modelTop - mapping.padY) / mapping.scale / mapping.originalHeight).coerceIn(0f, 1f)
        val normRight = ((modelRight - mapping.padX) / mapping.scale / mapping.originalWidth).coerceIn(0f, 1f)
        val normBottom = ((modelBottom - mapping.padY) / mapping.scale / mapping.originalHeight).coerceIn(0f, 1f)

        if (normLeft >= normRight || normTop >= normBottom) {
            return null
        }

        val normWidth = normRight - normLeft
        val normHeight = normBottom - normTop
        if (normWidth * normHeight < config.minAreaRatio) {
            return null
        }

        val pixelWidth = normWidth * mapping.originalWidth
        val pixelHeight = normHeight * mapping.originalHeight
        if (pixelWidth < config.minSidePixels || pixelHeight < config.minSidePixels) {
            return null
        }

        return OcrBoundingBox(
            left = normLeft,
            top = normTop,
            right = normRight,
            bottom = normBottom,
        )
    }

    private fun expandAndClamp(box: OcrBoundingBox, paddingRatio: Float): OcrBoundingBox {
        if (paddingRatio <= 0f) return box
        val padW = box.width * paddingRatio / 2f
        val padH = box.height * paddingRatio / 2f
        return OcrBoundingBox(
            left = (box.left - padW).coerceIn(0f, 1f),
            top = (box.top - padH).coerceIn(0f, 1f),
            right = (box.right + padW).coerceIn(0f, 1f),
            bottom = (box.bottom + padH).coerceIn(0f, 1f),
        )
    }

    private fun intersectionArea(a: OcrBoundingBox, b: OcrBoundingBox): Float {
        val interLeft = maxOf(a.left, b.left)
        val interTop = maxOf(a.top, b.top)
        val interRight = minOf(a.right, b.right)
        val interBottom = minOf(a.bottom, b.bottom)
        if (interLeft >= interRight || interTop >= interBottom) {
            return 0f
        }
        return (interRight - interLeft) * (interBottom - interTop)
    }

    private fun intersectionOverUnion(a: OcrBoundingBox, b: OcrBoundingBox): Float {
        val inter = intersectionArea(a, b)
        if (inter <= 0f) return 0f
        val union = (a.width * a.height) + (b.width * b.height) - inter
        return if (union <= 0f) 0f else inter / union
    }

    private fun containmentRatio(outer: OcrBoundingBox, inner: OcrBoundingBox): Float {
        val innerArea = inner.width * inner.height
        if (innerArea <= 0f) return 0f
        return intersectionArea(outer, inner) / innerArea
    }
}
