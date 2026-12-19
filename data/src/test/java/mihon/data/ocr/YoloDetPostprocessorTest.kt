package mihon.data.ocr

import mihon.data.ocr.YoloDetPostprocessor.LetterboxMapping
import mihon.data.ocr.YoloDetPostprocessor.OutputLayout
import mihon.data.ocr.YoloDetPostprocessor.YoloDetConfig
import mihon.domain.ocr.model.OcrBoundingBox
import mihon.domain.ocr.model.OcrTextOrientation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class YoloDetPostprocessorTest {

    @Test
    fun resolveLayoutAcceptsSupportedShapesAndRejectsInvalidOnes() {
        assertEquals(
            OutputLayout.NMS_BAKED_XYXY,
            YoloDetPostprocessor.resolveLayout(intArrayOf(1, 300, 6)),
        )
        assertEquals(
            OutputLayout.RAW_TRANSPOSED_XYWH,
            YoloDetPostprocessor.resolveLayout(intArrayOf(1, 5, 8400)),
        )
        assertEquals(
            OutputLayout.RAW_TRANSPOSED_XYWH,
            YoloDetPostprocessor.resolveLayout(intArrayOf(1, 6, 8400)),
        )

        assertThrows(IllegalArgumentException::class.java) {
            YoloDetPostprocessor.resolveLayout(intArrayOf(300, 6))
        }
        assertThrows(IllegalArgumentException::class.java) {
            YoloDetPostprocessor.resolveLayout(intArrayOf(2, 300, 6))
        }
        assertThrows(IllegalArgumentException::class.java) {
            YoloDetPostprocessor.resolveLayout(intArrayOf(1, 0, 6))
        }
        assertThrows(IllegalArgumentException::class.java) {
            YoloDetPostprocessor.resolveLayout(intArrayOf(1, 4, 8400))
        }
        assertThrows(IllegalArgumentException::class.java) {
            YoloDetPostprocessor.resolveLayout(intArrayOf(1, 10, 8))
        }
    }

    @Test
    fun decodeAndFilterRejectsFlatArraySizeMismatch() {
        val mapping = portraitMapping()
        assertThrows(IllegalArgumentException::class.java) {
            YoloDetPostprocessor.decodeAndFilter(
                rawOutput = FloatArray(10),
                outputShape = intArrayOf(1, 2, 6),
                mapping = mapping,
            )
        }
    }

    @Test
    fun decodeNmsBakedPortraitLetterboxNormalizedAndPixelCoords() {
        // Portrait page 1000x1600 letterboxed into 640x640: scale=0.4, content=400x640, padX=120, padY=0
        val mapping = portraitMapping()
        // Target original box: [250, 400, 750, 1200] -> norm [0.25, 0.25, 0.75, 0.75]
        // In 640 letterbox pixels: x0=220, y0=160, x1=420, y1=480
        val pixelRaw = floatArrayOf(
            220f,
            160f,
            420f,
            480f,
            0.90f,
            0f,
        )
        val fromPixel = YoloDetPostprocessor.decodeAndFilter(
            rawOutput = pixelRaw,
            outputShape = intArrayOf(1, 1, 6),
            mapping = mapping,
            config = YoloDetConfig(coordinatesNormalized = false, boxPaddingRatio = 0f),
        )
        assertEquals(1, fromPixel.size)
        assertBoxClose(OcrBoundingBox(0.25f, 0.25f, 0.75f, 0.75f), fromPixel[0])

        val normRaw = floatArrayOf(
            220f / 640f,
            160f / 640f,
            420f / 640f,
            480f / 640f,
            0.90f,
            0f,
        )
        val fromNorm = YoloDetPostprocessor.decodeAndFilter(
            rawOutput = normRaw,
            outputShape = intArrayOf(1, 1, 6),
            mapping = mapping,
            config = YoloDetConfig(coordinatesNormalized = true, boxPaddingRatio = 0f),
        )
        assertEquals(1, fromNorm.size)
        assertBoxClose(OcrBoundingBox(0.25f, 0.25f, 0.75f, 0.75f), fromNorm[0])
    }

    @Test
    fun decodeRawTransposedLandscapeLetterboxAndClassFiltering() {
        // Landscape double-spread 2000x1200 -> scale=0.32, content=640x384, padX=0, padY=128
        val mapping = LetterboxMapping(
            scale = 0.32f,
            padX = 0f,
            padY = 128f,
            originalWidth = 2000,
            originalHeight = 1200,
        )
        // Shape [1, 6, 8] (channels: cx, cy, w, h, cls0, cls1) -> dim2 > dim1
        val anchors = 8
        val raw = FloatArray(6 * anchors)

        // Anchor 0: cls0 wins (0.85 > 0.20), excluded when targetClassIds = setOf(1)
        // Original box: [200, 300, 600, 900] -> model px: x0=64, x1=192, y0=224, y1=416 -> cx=128, cy=320, w=128, h=192
        setRawAnchor(raw, anchors, 0, 128f, 320f, 128f, 192f, 0.85f, 0.20f)
        // Anchor 1: cls1 wins (0.80 > 0.10), included
        // Original box: [1000, 150, 1400, 750] -> model px: x0=320, x1=448, y0=176, y1=368 -> cx=384, cy=272, w=128, h=192
        setRawAnchor(raw, anchors, 1, 384f, 272f, 128f, 192f, 0.10f, 0.80f)

        val result = YoloDetPostprocessor.decodeAndFilter(
            rawOutput = raw,
            outputShape = intArrayOf(1, 6, anchors),
            mapping = mapping,
            config = YoloDetConfig(
                coordinatesNormalized = false,
                targetClassIds = setOf(1),
                boxPaddingRatio = 0f,
            ),
        )
        assertEquals(1, result.size)
        assertBoxClose(
            OcrBoundingBox(left = 0.50f, top = 0.125f, right = 0.70f, bottom = 0.625f),
            result[0],
        )
    }

    @Test
    fun filtersNonFiniteLowConfidenceDegenerateAndSubThresholdBoxes() {
        val mapping = LetterboxMapping(scale = 1f, padX = 0f, padY = 0f, originalWidth = 640, originalHeight = 640)
        val raw = floatArrayOf(
            Float.NaN, 10f, 100f, 100f, 0.9f, 0f, // NaN coord
            10f, 10f, 100f, 100f, Float.POSITIVE_INFINITY, 0f, // Infinite score
            10f, 10f, 100f, 100f, 0.10f, 0f, // Below confidence threshold
            200f, 100f, 100f, 200f, 0.95f, 0f, // Inverted / degenerate (left >= right)
            50f, 50f, 55f, 55f, 0.95f, 0f, // Too small (< 8px side & < minAreaRatio)
            300f, 100f, 400f, 250f, 0.75f, 0f, // Valid box
        )

        val result = YoloDetPostprocessor.decodeAndFilter(
            rawOutput = raw,
            outputShape = intArrayOf(1, 6, 6),
            mapping = mapping,
            config = YoloDetConfig(coordinatesNormalized = false, boxPaddingRatio = 0f),
        )
        assertEquals(1, result.size)
        assertBoxClose(
            OcrBoundingBox(300f / 640f, 100f / 640f, 400f / 640f, 250f / 640f),
            result[0],
        )
    }

    @Test
    fun appliesGreedyNmsContainmentSuppressionAndMaxDetectionsCap() {
        val mapping = LetterboxMapping(scale = 1f, padX = 0f, padY = 0f, originalWidth = 640, originalHeight = 640)
        val raw = floatArrayOf(
            100f, 100f, 300f, 300f, 0.95f, 0f, // Kept (#1)
            105f, 105f, 305f, 305f, 0.90f, 0f, // Suppressed by IoU NMS
            150f, 150f, 220f, 220f, 0.85f, 0f, // Suppressed by containment inside #1
            350f, 100f, 450f, 250f, 0.80f, 0f, // Kept (#2)
            480f, 100f, 600f, 250f, 0.70f, 0f, // Dropped by maxDetections=2
        )

        val result = YoloDetPostprocessor.decodeAndFilter(
            rawOutput = raw,
            outputShape = intArrayOf(1, 5, 6),
            mapping = mapping,
            config = YoloDetConfig(
                coordinatesNormalized = false,
                boxPaddingRatio = 0f,
                maxDetections = 2,
            ),
        )
        assertEquals(2, result.size)
        assertBoxClose(OcrBoundingBox(100f / 640f, 100f / 640f, 300f / 640f, 300f / 640f), result[0])
        assertBoxClose(OcrBoundingBox(350f / 640f, 100f / 640f, 450f / 640f, 250f / 640f), result[1])
    }

    @Test
    fun expandsPaddingSymmetricallyTotalTwoPercentAndClampsToUnitBounds() {
        val unitMapping =
            LetterboxMapping(scale = 0.64f, padX = 0f, padY = 0f, originalWidth = 1000, originalHeight = 1000)
        val raw = floatArrayOf(
            0f, 0f, 100f, 200f, 0.90f, 0f, // Clamped on left/top
            200f, 200f, 400f, 400f, 0.85f, 0f, // Unclamped center box
        )

        val result = YoloDetPostprocessor.decodeAndFilter(
            rawOutput = raw,
            outputShape = intArrayOf(1, 2, 6),
            mapping = unitMapping,
            config = YoloDetConfig(
                coordinatesNormalized = false,
                boxPaddingRatio = 0.02f,
            ),
        )
        assertEquals(2, result.size)
        assertEquals(0f, result[0].left)
        assertEquals(0f, result[0].top)
        assertTrue(result[0].right <= 1f && result[0].bottom <= 1f)

        val centerOrigLeft = 200f / 0.64f / 1000f
        val centerOrigRight = 400f / 0.64f / 1000f
        val centerOrigW = centerOrigRight - centerOrigLeft
        // +2% total width => +1% per side
        assertEquals(centerOrigLeft - centerOrigW * 0.01f, result[1].left, 1e-4f)
        assertEquals(centerOrigRight + centerOrigW * 0.01f, result[1].right, 1e-4f)
    }

    @Test
    fun inferOrientationUsesPixelAspectRatioThreshold() {
        val tallBubble = OcrBoundingBox(0.1f, 0.1f, 0.2f, 0.4f) // 100x480 on 1000x1600
        val wideBubble = OcrBoundingBox(0.1f, 0.1f, 0.5f, 0.2f) // 400x160 on 1000x1600
        val squareBubble = OcrBoundingBox(0.1f, 0.1f, 0.26f, 0.2f) // 160x160 on 1000x1600

        assertEquals(OcrTextOrientation.Vertical, YoloDetPostprocessor.inferOrientation(tallBubble, 1000, 1600))
        assertEquals(OcrTextOrientation.Horizontal, YoloDetPostprocessor.inferOrientation(wideBubble, 1000, 1600))
        assertEquals(OcrTextOrientation.Horizontal, YoloDetPostprocessor.inferOrientation(squareBubble, 1000, 1600))
    }

    private fun portraitMapping(): LetterboxMapping = LetterboxMapping(
        scale = 0.4f,
        padX = 120f,
        padY = 0f,
        originalWidth = 1000,
        originalHeight = 1600,
    )

    private fun setRawAnchor(
        buffer: FloatArray,
        anchors: Int,
        index: Int,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        cls0: Float,
        cls1: Float,
    ) {
        buffer[index] = cx
        buffer[anchors + index] = cy
        buffer[2 * anchors + index] = w
        buffer[3 * anchors + index] = h
        buffer[4 * anchors + index] = cls0
        buffer[5 * anchors + index] = cls1
    }

    private fun assertBoxClose(expected: OcrBoundingBox, actual: OcrBoundingBox, tol: Float = 1e-4f) {
        assertEquals(expected.left, actual.left, tol)
        assertEquals(expected.top, actual.top, tol)
        assertEquals(expected.right, actual.right, tol)
        assertEquals(expected.bottom, actual.bottom, tol)
    }
}
