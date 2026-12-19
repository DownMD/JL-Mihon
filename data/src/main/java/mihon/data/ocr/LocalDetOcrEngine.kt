package mihon.data.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import com.google.ai.edge.litert.TensorType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import mihon.data.ocr.YoloDetPostprocessor.LetterboxMapping
import mihon.data.ocr.YoloDetPostprocessor.YoloDetConfig
import mihon.domain.ocr.exception.OcrException
import mihon.domain.ocr.model.OcrBoundingBox
import tachiyomi.core.common.util.system.ReadingDirection
import tachiyomi.core.common.util.system.ReadingOrderSorter
import tachiyomi.core.common.util.system.logcat
import java.io.FileNotFoundException
import kotlin.math.roundToInt
import kotlin.system.measureNanoTime

internal class LocalDetOcrEngine(
    private val context: Context,
    private val environment: Environment,
    private val modelPath: String = DEFAULT_MODEL_PATH,
    private val config: YoloDetConfig = DEFAULT_CONFIG,
) : DetOcrEngine {

    private lateinit var compiledModel: CompiledModel
    private lateinit var inputBuffers: List<TensorBuffer>
    private lateinit var outputBuffers: List<TensorBuffer>
    private lateinit var validatedOutputShape: IntArray

    private lateinit var scratchBitmap: Bitmap
    private lateinit var scratchCanvas: Canvas
    private lateinit var scratchPaint: Paint
    private lateinit var pixelBuffer: IntArray
    private lateinit var inputFloatBuffer: FloatArray
    private val destinationRect = Rect()

    private val inferenceMutex = Mutex()

    @Volatile
    private var initialized = false

    @Volatile
    private var failed = false

    @Volatile
    private var lastFailureCause: Throwable? = null

    suspend fun ensureInitialized() {
        if (initialized) return
        if (failed) throw OcrException.InitializationError(lastFailureCause)

        inferenceMutex.withLock {
            if (initialized) return
            if (failed) throw OcrException.InitializationError(lastFailureCause)
            initInternal()
        }
    }

    private fun initInternal() {
        val startNanos = System.nanoTime()
        try {
            val cpuThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val options = CompiledModel.Options(Accelerator.CPU).apply {
                cpuOptions = CompiledModel.CpuOptions(cpuThreads, null, null)
            }

            compiledModel = CompiledModel.create(
                context.assets,
                modelPath,
                options,
                environment,
            )
            inputBuffers = compiledModel.createInputBuffers()
            outputBuffers = compiledModel.createOutputBuffers()

            if (inputBuffers.size != 1) {
                throw IllegalStateException("Expected 1 input buffer for $modelPath, found ${inputBuffers.size}")
            }
            if (outputBuffers.isEmpty()) {
                throw IllegalStateException("Expected at least 1 output buffer for $modelPath")
            }

            validatedOutputShape = validateAndResolveOutputShape()

            val size = config.inputSize
            scratchBitmap = createBitmap(size, size)
            scratchCanvas = Canvas(scratchBitmap)
            scratchPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
                isAntiAlias = true
            }
            pixelBuffer = IntArray(size * size)
            inputFloatBuffer = FloatArray(size * size * 3)

            initialized = true
            val coldInitMs = (System.nanoTime() - startNanos) / 1_000_000
            logcat(LogPriority.INFO) {
                "LocalDetOcrEngine initialized path=$modelPath cpuThreads=$cpuThreads " +
                    "outputShape=${validatedOutputShape.contentToString()} coldInitMs=$coldInitMs"
            }
        } catch (e: Throwable) {
            failed = true
            lastFailureCause = e
            logcat(LogPriority.ERROR, e) { "Failed to initialize LocalDetOcrEngine ($modelPath)" }
            closeInternal()
            throw OcrException.InitializationError(e)
        }
    }

    private fun validateAndResolveOutputShape(): IntArray {
        val sig = config.signatureName
        val inputName = config.inputTensorName
        val outputName = config.outputTensorName

        if (sig != null && inputName != null && outputName != null) {
            val inputType = compiledModel.getInputTensorType(inputName, sig)
            if (inputType.elementType != TensorType.ElementType.FLOAT) {
                throw IllegalStateException(
                    "Expected FLOAT input tensor for $inputName, got ${inputType.elementType}",
                )
            }
            val expectedInput = intArrayOf(1, config.inputSize, config.inputSize, 3)
            val actualInput = inputType.layout?.dimensions?.toIntArray()
            if (actualInput == null || !actualInput.contentEquals(expectedInput)) {
                throw IllegalStateException(
                    "Expected input shape ${expectedInput.contentToString()}, got ${actualInput?.contentToString()}",
                )
            }

            val outputType = compiledModel.getOutputTensorType(outputName, sig)
            if (outputType.elementType != TensorType.ElementType.FLOAT) {
                throw IllegalStateException(
                    "Expected FLOAT output tensor for $outputName, got ${outputType.elementType}",
                )
            }
            val outputDims = outputType.layout?.dimensions?.toIntArray()
                ?: throw IllegalStateException("Output tensor $outputName has null layout dimensions")
            YoloDetPostprocessor.resolveLayout(outputDims)
            return outputDims
        }

        val configuredShape = config.outputShape
            ?: throw IllegalStateException(
                "YoloDetConfig requires either (signatureName, inputTensorName, outputTensorName) or explicit outputShape",
            )
        YoloDetPostprocessor.resolveLayout(configuredShape)
        return configuredShape.copyOf()
    }

    override suspend fun detectTextRegions(image: Bitmap): List<OcrBoundingBox> {
        ensureInitialized()

        val totalStart = System.nanoTime()
        var preprocessNanos = 0L
        var inferenceNanos = 0L
        var postprocessNanos = 0L

        val orderedBoxes = inferenceMutex.withLock {
            require(!image.isRecycled) { "Input bitmap is recycled" }

            lateinit var mapping: LetterboxMapping
            preprocessNanos = measureNanoTime {
                mapping = preprocessImage(image)
                inputBuffers[0].writeFloat(inputFloatBuffer)
            }

            lateinit var rawOutput: FloatArray
            inferenceNanos = measureNanoTime {
                compiledModel.run(inputBuffers, outputBuffers)
                rawOutput = outputBuffers[0].readFloat()
            }

            val decodedBoxes: List<OcrBoundingBox>
            postprocessNanos = measureNanoTime {
                if (rawOutput.size >= 30 && validatedOutputShape.size == 3 && validatedOutputShape[2] == 6) {
                    val sample = (0 until minOf(5, validatedOutputShape[1])).joinToString(" | ") { i ->
                        val off = i * 6
                        "x0=%.3f y0=%.3f x1=%.3f y1=%.3f c=%.3f cls=%.0f".format(
                            rawOutput[off],
                            rawOutput[off + 1],
                            rawOutput[off + 2],
                            rawOutput[off + 3],
                            rawOutput[off + 4],
                            rawOutput[off + 5],
                        )
                    }
                    logcat(LogPriority.DEBUG) { "LocalDetOcrEngine top5 raw: $sample" }
                }
                decodedBoxes = YoloDetPostprocessor.decodeAndFilter(
                    rawOutput = rawOutput,
                    outputShape = validatedOutputShape,
                    mapping = mapping,
                    config = config,
                )
            }

            if (decodedBoxes.size <= 1) {
                decodedBoxes
            } else {
                val rects = decodedBoxes.map { box ->
                    Rect(
                        (box.left * image.width).roundToInt(),
                        (box.top * image.height).roundToInt(),
                        (box.right * image.width).roundToInt(),
                        (box.bottom * image.height).roundToInt(),
                    )
                }
                val sortedIndices = ReadingOrderSorter.sort(rects, ReadingDirection.RTL)
                sortedIndices.map { decodedBoxes[it] }
            }
        }

        val totalMs = (System.nanoTime() - totalStart) / 1_000_000
        logcat(LogPriority.INFO) {
            "LocalDetOcrEngine regions=${orderedBoxes.size} " +
                "preprocessMs=${preprocessNanos / 1_000_000} " +
                "inferenceMs=${inferenceNanos / 1_000_000} " +
                "postprocessMs=${postprocessNanos / 1_000_000} " +
                "totalMs=$totalMs"
        }

        return orderedBoxes
    }

    private fun preprocessImage(bitmap: Bitmap): LetterboxMapping {
        val size = config.inputSize
        scratchCanvas.drawColor(Color.WHITE, PorterDuff.Mode.SRC)

        val srcW = bitmap.width.toFloat()
        val srcH = bitmap.height.toFloat()
        val scale = minOf(size / srcW, size / srcH)
        val contentW = (srcW * scale).roundToInt().coerceAtLeast(1)
        val contentH = (srcH * scale).roundToInt().coerceAtLeast(1)
        val padX = (size - contentW) / 2f
        val padY = (size - contentH) / 2f

        destinationRect.set(
            padX.roundToInt(),
            padY.roundToInt(),
            (padX + contentW).roundToInt(),
            (padY + contentH).roundToInt(),
        )
        scratchCanvas.drawBitmap(bitmap, null, destinationRect, scratchPaint)

        scratchBitmap.getPixels(pixelBuffer, 0, size, 0, 0, size, size)

        // Populate NHWC RGB float buffer in [0.0, 1.0]
        val lut = BYTE_TO_UNIT_FLOAT
        var outIndex = 0
        for (pixel in pixelBuffer) {
            inputFloatBuffer[outIndex++] = lut[(pixel shr 16) and 0xFF]
            inputFloatBuffer[outIndex++] = lut[(pixel shr 8) and 0xFF]
            inputFloatBuffer[outIndex++] = lut[pixel and 0xFF]
        }

        return LetterboxMapping(
            scale = scale,
            padX = padX,
            padY = padY,
            originalWidth = bitmap.width,
            originalHeight = bitmap.height,
        )
    }

    /**
     * Releases native LiteRT and bitmap resources synchronously.
     * Callers must hold OcrEngineLocks.withAllLocks; this intentionally does not acquire inferenceMutex.
     */
    override fun close() {
        initialized = false
        closeInternal()
    }

    private fun closeInternal() {
        try {
            if (::inputBuffers.isInitialized) {
                inputBuffers.forEach { it.close() }
            }
            if (::outputBuffers.isInitialized) {
                outputBuffers.forEach { it.close() }
            }
            if (::compiledModel.isInitialized) {
                compiledModel.close()
            }
            if (::scratchBitmap.isInitialized && !scratchBitmap.isRecycled) {
                scratchBitmap.recycle()
            }
            logcat(LogPriority.INFO) { "LocalDetOcrEngine closed" }
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "Error closing LocalDetOcrEngine" }
        }
    }

    companion object {
        internal const val DEFAULT_MODEL_PATH = "ocr_det/model.tflite"
        private const val TEXT_CLASS_ID = 1
        internal val DEFAULT_CONFIG = YoloDetConfig(
            inputSize = 640,
            coordinatesNormalized = true,
            confidenceThreshold = 0.25f,
            targetClassIds = setOf(TEXT_CLASS_ID),
            outputShape = intArrayOf(1, 300, 6),
        )
        private val BYTE_TO_UNIT_FLOAT = FloatArray(256) { it * (1f / 255f) }

        internal fun isModelAssetPresent(
            context: Context,
            modelPath: String = DEFAULT_MODEL_PATH,
        ): Boolean {
            return try {
                context.assets.openFd(modelPath).use { true }
            } catch (_: FileNotFoundException) {
                val parentDir = modelPath.substringBeforeLast('/', missingDelimiterValue = "")
                val fileName = modelPath.substringAfterLast('/')
                try {
                    context.assets.list(parentDir)?.contains(fileName) == true
                } catch (_: Throwable) {
                    false
                }
            } catch (e: Throwable) {
                logcat(LogPriority.WARN, e) {
                    "Unexpected error probing detector asset $modelPath"
                }
                false
            }
        }
    }
}
