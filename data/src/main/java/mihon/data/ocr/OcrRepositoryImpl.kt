package mihon.data.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.google.ai.edge.litert.Environment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import mihon.domain.ocr.exception.OcrException
import mihon.domain.ocr.model.OcrBoundingBox
import mihon.domain.ocr.model.OcrImage
import mihon.domain.ocr.model.OcrModel
import mihon.domain.ocr.model.OcrPageResult
import mihon.domain.ocr.model.OcrRegion
import mihon.domain.ocr.model.OcrScanPriority
import mihon.domain.ocr.model.OcrTextOrientation
import mihon.domain.ocr.repository.OcrRepository
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.core.common.util.system.logcat
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * OCR repository implementation that manages engine selection, page scanning, and OCR cache.
 */
class OcrRepositoryImpl(
    private val context: Context,
) : OcrRepository {
    private val preferenceStore = AndroidPreferenceStore(context)
    private val ocrModelPref = preferenceStore.getEnum("pref_ocr_model", OcrModel.LEGACY)
    private val useFallbackModelsPref = preferenceStore.getBoolean("pref_use_fallback_models", true)

    private val environmentResult by lazy {
        runCatching { Environment.create() }
            .onFailure { error ->
                logcat(LogPriority.WARN, error) {
                    "LiteRT environment unavailable; local OCR engines will fall back"
                }
            }
    }

    private val textPostprocessor by lazy { TextPostprocessor() }
    private val cacheStore by lazy { OcrCacheStore(context) }

    private var legacyEngine: LegacyOcrEngine? = null
    private var fastEngine: FastOcrEngine? = null
    private var glensEngine: GlensOcrEngine? = null
    private var owOcrEngine: OwOcrEngine? = null
    private var detEngine: DetOcrEngine? = null

    private val engineLocks = OcrEngineLocks()
    private val cleanupMutex = Mutex()
    private val sessionMutex = Mutex()
    private val operationMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val taskQueue = PrioritizedTaskQueue(scope) {
        scope.launch {
            performDeferredCleanupIfIdle()
        }
    }

    private val _cachedPageUpdates = MutableSharedFlow<Pair<Long, Int>>(extraBufferCapacity = 32)
    override val cachedPageUpdates: SharedFlow<Pair<Long, Int>> = _cachedPageUpdates.asSharedFlow()

    private var cleanupRequested = false

    private var activeScanSessions = 0
    private var activeOperations = 0
    private val failedLocalRecognizers = mutableMapOf<EngineType, Throwable>()

    internal enum class EngineType {
        LEGACY,
        FAST,
        GLENS,
        OWOCR,
    }

    private fun selectedEngineType(): EngineType {
        return when (ocrModelPref.get()) {
            OcrModel.LEGACY -> EngineType.LEGACY
            OcrModel.FAST -> EngineType.FAST
            OcrModel.GLENS -> EngineType.GLENS
            OcrModel.OWOCR -> EngineType.OWOCR
        }
    }

    private fun isConnectivityFailure(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (
                current is UnknownHostException ||
                current is ConnectException ||
                current is SocketTimeoutException ||
                current.message?.contains("Unable to resolve host", ignoreCase = true) == true
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private fun fallbackFor(type: EngineType): EngineType {
        return when (type) {
            EngineType.GLENS -> EngineType.FAST
            EngineType.FAST -> EngineType.GLENS
            EngineType.LEGACY -> EngineType.GLENS
            EngineType.OWOCR -> EngineType.GLENS
        }
    }

    private fun requireEnvironment(): Environment {
        return environmentResult.getOrElse { cause ->
            throw OcrException.InitializationError(cause)
        }
    }

    private fun localOcrAvailable(): Boolean {
        return environmentResult.isSuccess
    }

    private fun engineFor(type: EngineType): OcrEngine {
        return when (type) {
            EngineType.FAST -> {
                fastEngine ?: FastOcrEngine(context, requireEnvironment(), textPostprocessor).also {
                    fastEngine = it
                }
            }
            EngineType.LEGACY -> {
                legacyEngine ?: LegacyOcrEngine(context, requireEnvironment(), textPostprocessor).also {
                    legacyEngine = it
                }
            }
            EngineType.GLENS -> {
                glensEngine ?: GlensOcrEngine().also {
                    glensEngine = it
                }
            }
            EngineType.OWOCR -> {
                owOcrEngine ?: OwOcrEngine(context).also {
                    owOcrEngine = it
                }
            }
        }
    }

    private fun detectionEngine(): DetOcrEngine {
        return detEngine ?: (
            if (localOcrAvailable() && LocalDetOcrEngine.isModelAssetPresent(context)) {
                LocalDetOcrEngine(context, requireEnvironment())
            } else {
                logcat(LogPriority.INFO) {
                    "Local text detector unavailable (env=${localOcrAvailable()}, " +
                        "asset=${LocalDetOcrEngine.isModelAssetPresent(context)}); using UnavailableDetOcrEngine"
                }
                UnavailableDetOcrEngine()
            }
            ).also {
            detEngine = it
        }
    }

    private suspend fun recognizeWithEngine(type: EngineType, image: Bitmap): String {
        return engineLocks.withTextEngineLock(type) {
            engineFor(type).recognizeText(image)
        }
    }

    private suspend fun recognizeWithFallback(primary: EngineType, image: Bitmap): String {
        return try {
            recognizeWithEngine(primary, image)
        } catch (primaryError: Throwable) {
            if (primaryError is CancellationException) throw primaryError

            if (!useFallbackModelsPref.get()) {
                throw primaryError
            }

            val fallback = fallbackFor(primary)
            if (fallback == primary) {
                throw primaryError
            }

            logcat(LogPriority.WARN, primaryError) {
                "OCR (${primary.name.lowercase()}) failed, falling back to ${fallback.name.lowercase()}"
            }

            try {
                recognizeWithEngine(fallback, image)
            } catch (fallbackError: Throwable) {
                if (fallbackError is CancellationException) throw fallbackError
                primaryError.addSuppressed(fallbackError)
                throw primaryError
            }
        }
    }

    override suspend fun recognizeText(image: OcrImage): String {
        return withActiveOperation {
            submitTask(PrioritizedTaskQueue.Priority.HIGH) {
                image.useBitmap { bitmap ->
                    recognizeWithFallback(selectedEngineType(), bitmap)
                }
            }
        }
    }

    override suspend fun scanPage(
        chapterId: Long,
        pageIndex: Int,
        image: OcrImage,
        priority: OcrScanPriority,
    ): OcrPageResult {
        val queuePriority = priority.toQueuePriority()
        return withActiveOperation {
            val result = when (val selectedModel = ocrModelPref.get()) {
                OcrModel.GLENS -> scanWithGlens(
                    chapterId = chapterId,
                    pageIndex = pageIndex,
                    image = image,
                    modelKey = selectedModel,
                    priority = queuePriority,
                )
                OcrModel.LEGACY -> scanLocalOrFallback(
                    chapterId = chapterId,
                    pageIndex = pageIndex,
                    image = image,
                    modelKey = selectedModel,
                    type = EngineType.LEGACY,
                    priority = queuePriority,
                )
                OcrModel.FAST -> scanLocalOrFallback(
                    chapterId = chapterId,
                    pageIndex = pageIndex,
                    image = image,
                    modelKey = selectedModel,
                    type = EngineType.FAST,
                    priority = queuePriority,
                )
                OcrModel.OWOCR -> scanOwOcrOrFallback(
                    chapterId = chapterId,
                    pageIndex = pageIndex,
                    image = image,
                    modelKey = selectedModel,
                    priority = queuePriority,
                )
            }

            cacheStore.upsert(result)
            _cachedPageUpdates.tryEmit(chapterId to pageIndex)
            result
        }
    }

    override suspend fun getCachedPage(
        chapterId: Long,
        pageIndex: Int,
    ): OcrPageResult? {
        return cacheStore.getPage(
            chapterId = chapterId,
            pageIndex = pageIndex,
        )
    }

    override suspend fun getCachedChapterIds(chapterIds: Collection<Long>): Set<Long> {
        return cacheStore.getCachedChapterIds(
            chapterIds = chapterIds,
        )
    }

    override suspend fun clearCachedChapter(chapterId: Long) {
        cacheStore.clearChapter(chapterId)
    }

    override suspend fun clearCache() {
        cacheStore.clear()
    }

    override suspend fun getCacheSizeBytes(): Long {
        return cacheStore.sizeBytes()
    }

    override suspend fun <T> withScanSession(block: suspend () -> T): T {
        sessionMutex.withLock {
            activeScanSessions++
        }

        return try {
            block()
        } finally {
            sessionMutex.withLock {
                activeScanSessions--
            }
            performDeferredCleanupIfIdle()
        }
    }

    private suspend fun scanLocalOrFallback(
        chapterId: Long,
        pageIndex: Int,
        image: OcrImage,
        modelKey: OcrModel,
        type: EngineType,
        priority: PrioritizedTaskQueue.Priority,
    ): OcrPageResult {
        return runLocalWithFallback(
            useFallback = { useFallbackModelsPref.get() },
            onFallback = { error ->
                val stage = if (error is OcrException.DetectionUnavailable) {
                    "local detection unavailable"
                } else {
                    "local OCR initialization failed (${type.name.lowercase()})"
                }
                logcat(LogPriority.WARN, error) {
                    "OCR scanning redirected to glens because $stage (requested=${modelKey.name})"
                }
            },
            scanLocal = {
                scanLocally(
                    chapterId = chapterId,
                    pageIndex = pageIndex,
                    image = image,
                    modelKey = modelKey,
                    type = type,
                    priority = priority,
                )
            },
            scanFallback = {
                scanWithGlens(
                    chapterId = chapterId,
                    pageIndex = pageIndex,
                    image = image,
                    modelKey = OcrModel.GLENS,
                    priority = priority,
                )
            },
        )
    }

    private suspend fun scanWithGlens(
        chapterId: Long,
        pageIndex: Int,
        image: OcrImage,
        modelKey: OcrModel,
        priority: PrioritizedTaskQueue.Priority,
    ): OcrPageResult {
        val result = try {
            submitTask(priority) {
                image.useBitmap { bitmap ->
                    engineLocks.withTextEngineLock(EngineType.GLENS) {
                        val engine = glensEngine ?: GlensOcrEngine().also {
                            glensEngine = it
                        }
                        engine.recognizePage(bitmap)
                    }
                }
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            if (isConnectivityFailure(error)) {
                throw OcrException.ConnectionError(error)
            }
            throw error
        }
        return OcrPageResult(
            chapterId = chapterId,
            pageIndex = pageIndex,
            ocrModel = modelKey,
            imageWidth = image.width,
            imageHeight = image.height,
            regions = result.regions,
        )
    }

    private suspend fun scanWithOwOcr(
        chapterId: Long,
        pageIndex: Int,
        image: OcrImage,
        modelKey: OcrModel,
        priority: PrioritizedTaskQueue.Priority,
    ): OcrPageResult {
        val result = try {
            submitTask(priority) {
                image.useBitmap { bitmap ->
                    engineLocks.withTextEngineLock(EngineType.OWOCR) {
                        val engine = owOcrEngine ?: OwOcrEngine(context).also {
                            owOcrEngine = it
                        }
                        engine.recognizePage(bitmap)
                    }
                }
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            if (isConnectivityFailure(error)) {
                throw OcrException.ConnectionError(error)
            }
            throw error
        }
        return OcrPageResult(
            chapterId = chapterId,
            pageIndex = pageIndex,
            ocrModel = modelKey,
            imageWidth = image.width,
            imageHeight = image.height,
            regions = result,
        )
    }

    private suspend fun scanOwOcrOrFallback(
        chapterId: Long,
        pageIndex: Int,
        image: OcrImage,
        modelKey: OcrModel,
        priority: PrioritizedTaskQueue.Priority,
    ): OcrPageResult {
        return try {
            scanWithOwOcr(
                chapterId = chapterId,
                pageIndex = pageIndex,
                image = image,
                modelKey = modelKey,
                priority = priority,
            )
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            if (!useFallbackModelsPref.get()) {
                throw e
            }
            logcat(LogPriority.WARN, e) {
                "OwOCR scanning failed, falling back to glens"
            }
            scanWithGlens(
                chapterId = chapterId,
                pageIndex = pageIndex,
                image = image,
                modelKey = modelKey,
                priority = priority,
            )
        }
    }

    private suspend fun ensureLocalRecognizerReady(type: EngineType) {
        synchronized(failedLocalRecognizers) {
            failedLocalRecognizers[type]?.let { cause ->
                throw OcrException.InitializationError(cause)
            }
        }
        try {
            engineLocks.withTextEngineLock(type) {
                when (val engine = engineFor(type)) {
                    is FastOcrEngine -> engine.ensureInitialized()
                    is LegacyOcrEngine -> engine.ensureInitialized()
                }
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            synchronized(failedLocalRecognizers) {
                failedLocalRecognizers[type] = e
            }
            if (e is OcrException.InitializationError) throw e
            throw OcrException.InitializationError(e)
        }
    }

    private suspend fun scanLocally(
        chapterId: Long,
        pageIndex: Int,
        image: OcrImage,
        modelKey: OcrModel,
        type: EngineType,
        priority: PrioritizedTaskQueue.Priority,
    ): OcrPageResult {
        // Check recognizer readiness before running full-page detection
        ensureLocalRecognizerReady(type)

        val regions = submitTask(priority) {
            image.useBitmap { bitmap ->
                val boxes = engineLocks.withDetectionLock {
                    val engine = detectionEngine()
                    engine.detectTextRegions(bitmap)
                }.filter(OcrBoundingBox::isValid)

                var nextOrder = 0
                boxes.mapNotNull { box ->
                    val crop = cropBitmap(bitmap, box) ?: return@mapNotNull null
                    val text = try {
                        recognizeWithEngine(type, crop).trim()
                    } finally {
                        if (!crop.isRecycled) {
                            crop.recycle()
                        }
                    }
                    if (text.isBlank()) {
                        null
                    } else {
                        OcrRegion(
                            order = nextOrder++,
                            text = text,
                            boundingBox = box,
                            textOrientation = YoloDetPostprocessor.inferOrientation(box, image.width, image.height),
                        )
                    }
                }
            }
        }

        return OcrPageResult(
            chapterId = chapterId,
            pageIndex = pageIndex,
            ocrModel = modelKey,
            imageWidth = image.width,
            imageHeight = image.height,
            regions = regions,
        )
    }

    internal fun OcrScanPriority.toQueuePriority(): PrioritizedTaskQueue.Priority {
        return when (this) {
            OcrScanPriority.NORMAL -> PrioritizedTaskQueue.Priority.NORMAL
            OcrScanPriority.LOW -> PrioritizedTaskQueue.Priority.LOW
        }
    }

    private fun cropBitmap(
        image: Bitmap,
        box: OcrBoundingBox,
    ): Bitmap? {
        val left = (box.left * image.width).toInt().coerceIn(0, image.width - 1)
        val top = (box.top * image.height).toInt().coerceIn(0, image.height - 1)
        val right = (box.right * image.width).toInt().coerceIn(left + 1, image.width)
        val bottom = (box.bottom * image.height).toInt().coerceIn(top + 1, image.height)

        val rect = Rect(left, top, right, bottom)
        if (rect.width() <= 0 || rect.height() <= 0) {
            return null
        }

        return Bitmap.createBitmap(image, rect.left, rect.top, rect.width(), rect.height())
    }

    override fun cleanup() {
        scope.launch {
            cleanupMutex.withLock {
                cleanupRequested = true
            }
            performDeferredCleanupIfIdle()
        }
    }

    private suspend fun <T> submitTask(
        priority: PrioritizedTaskQueue.Priority,
        block: suspend () -> T,
    ): T {
        return taskQueue.submit(priority, block)
    }

    private suspend fun <T> withActiveOperation(block: suspend () -> T): T {
        operationMutex.withLock {
            activeOperations++
        }

        return try {
            block()
        } finally {
            operationMutex.withLock {
                activeOperations--
            }
            performDeferredCleanupIfIdle()
        }
    }

    private suspend fun performDeferredCleanupIfIdle() {
        val shouldCleanup = cleanupMutex.withLock {
            if (!cleanupRequested || !taskQueue.isIdle() || hasActiveOperations() || hasActiveScanSessions()) {
                return@withLock false
            }

            cleanupRequested = false
            true
        }

        if (!shouldCleanup) {
            return
        }

        try {
            closeEngines()
            cacheStore.close()
            logcat(LogPriority.INFO) { "OcrRepositoryImpl cleaned up successfully" }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Error cleaning up OcrRepositoryImpl" }
        }
    }

    private suspend fun <T> OcrImage.useBitmap(
        block: suspend (Bitmap) -> T,
    ): T {
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        return try {
            block(bitmap)
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    private suspend fun hasActiveScanSessions(): Boolean {
        return sessionMutex.withLock { activeScanSessions > 0 }
    }

    private suspend fun hasActiveOperations(): Boolean {
        return operationMutex.withLock { activeOperations > 0 }
    }

    private suspend fun closeEngines() {
        engineLocks.withAllLocks {
            legacyEngine?.close()
            legacyEngine = null

            fastEngine?.close()
            fastEngine = null

            glensEngine?.close()
            glensEngine = null

            owOcrEngine?.close()
            owOcrEngine = null

            detEngine?.close()
            detEngine = null

            synchronized(failedLocalRecognizers) {
                failedLocalRecognizers.clear()
            }
        }
    }

    internal companion object {
        internal suspend fun runLocalWithFallback(
            useFallback: () -> Boolean,
            onFallback: (Throwable) -> Unit,
            scanLocal: suspend () -> OcrPageResult,
            scanFallback: suspend () -> OcrPageResult,
        ): OcrPageResult {
            return try {
                scanLocal()
            } catch (e: OcrException.DetectionUnavailable) {
                if (!useFallback()) throw e
                onFallback(e)
                scanFallback()
            } catch (e: OcrException.InitializationError) {
                if (!useFallback()) throw e
                onFallback(e)
                scanFallback()
            }
        }
    }
}
