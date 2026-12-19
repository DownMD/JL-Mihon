package eu.kanade.tachiyomi.ui.reader

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.net.Uri
import eu.kanade.tachiyomi.data.ocr.decodeArchiveBitmap
import eu.kanade.tachiyomi.data.ocr.decodeArchiveBitmapRegion
import eu.kanade.tachiyomi.ui.reader.model.ChapterLookupEntry
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.util.storage.getUriCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.domain.companion.service.JapaneseLearningPreferences
import mihon.domain.ocr.model.OcrBoundingBox
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

class SessionLookupController(
    private val context: Application?,
    private val japaneseLearningPreferences: JapaneseLearningPreferences,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val cropPanelToUri: suspend (
        chapterId: Long,
        key: String,
        page: ReaderPage?,
        boundingBox: OcrBoundingBox?,
        fallbackPageUri: () -> Uri?,
    ) -> String? = { chapterId, key, page, boundingBox, fallbackPageUri ->
        defaultCropPanelToUri(
            context = context,
            chapterId = chapterId,
            key = key,
            page = page,
            boundingBox = boundingBox,
            fallbackPageUri = fallbackPageUri,
        )
    },
) {
    private val stateMutex = Mutex()
    private var activeChapterId: Long? = null
    private val entries = LinkedHashMap<String, ChapterLookupEntry>()
    private val manuallyExportedKeys = mutableSetOf<String>()
    private val shownRecapChapterIds = mutableSetOf<Long>()
    private val pendingCropJobs = mutableMapOf<Long, MutableList<Job>>()

    init {
        sweepCropCacheDir()
    }

    fun onActiveChapterChanged(newChapterId: Long?) {
        if (newChapterId == null || newChapterId == activeChapterId) return
        val previousChapterId = activeChapterId
        activeChapterId = newChapterId
        scope.launch {
            stateMutex.withLock {
                if (previousChapterId != null) {
                    pendingCropJobs.remove(previousChapterId)?.forEach { it.cancel() }
                }
                entries.clear()
                manuallyExportedKeys.clear()
            }
        }
    }

    fun recordLookup(
        chapterId: Long,
        entry: ChapterLookupEntry,
        page: ReaderPage?,
        boundingBox: OcrBoundingBox?,
        fallbackPageUri: () -> Uri?,
    ) {
        if (!japaneseLearningPreferences.chapterRecapEnabled().get()) return

        scope.launch {
            val shouldCrop = stateMutex.withLock {
                if (activeChapterId != null && activeChapterId != chapterId) {
                    return@withLock false
                }
                if (activeChapterId == null) {
                    activeChapterId = chapterId
                }
                if (entry.key in manuallyExportedKeys || entries.containsKey(entry.key)) {
                    return@withLock false
                }
                entries[entry.key] = entry
                true
            }
            if (!shouldCrop) return@launch

            val cropJob = scope.launch {
                val uriString = try {
                    cropPanelToUri(chapterId, entry.key, page, boundingBox, fallbackPageUri)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logcat(LogPriority.DEBUG, e) { "Failed to capture panel crop for ${entry.expression}" }
                    null
                }
                if (!uriString.isNullOrBlank()) {
                    stateMutex.withLock {
                        val current = entries[entry.key]
                        if (current != null && current.chapterId == chapterId) {
                            entries[entry.key] = current.copy(
                                croppedPanelUri = uriString,
                                termCard = current.termCard.copy(pictureUrl = uriString),
                            )
                        }
                    }
                }
            }

            stateMutex.withLock {
                pendingCropJobs.getOrPut(chapterId) { mutableListOf() }.add(cropJob)
            }
            cropJob.invokeOnCompletion {
                scope.launch {
                    stateMutex.withLock {
                        pendingCropJobs[chapterId]?.remove(cropJob)
                    }
                }
            }
        }
    }

    fun markManuallyExported(expression: String, reading: String) {
        val key = lookupKey(expression, reading)
        scope.launch {
            stateMutex.withLock {
                manuallyExportedKeys.add(key)
                entries.remove(key)
            }
        }
    }

    suspend fun consumeSnapshotIfEligible(
        chapterId: Long,
        cropWaitTimeoutMs: Long = CROP_WAIT_TIMEOUT_MS,
    ): List<ChapterLookupEntry>? {
        if (!japaneseLearningPreferences.chapterRecapEnabled().get()) return null

        val jobsToWait = stateMutex.withLock {
            if (chapterId in shownRecapChapterIds) return null
            if (activeChapterId != chapterId || entries.isEmpty()) return null
            pendingCropJobs[chapterId]?.toList().orEmpty()
        }

        if (jobsToWait.isNotEmpty()) {
            withTimeoutOrNull(cropWaitTimeoutMs) {
                jobsToWait.joinAll()
            }
        }

        return stateMutex.withLock {
            if (chapterId in shownRecapChapterIds) return null
            if (activeChapterId != chapterId || entries.isEmpty()) return null
            shownRecapChapterIds.add(chapterId)
            val snapshot = entries.values.toList()
            entries.clear()
            pendingCropJobs.remove(chapterId)?.forEach { it.cancel() }
            snapshot
        }
    }

    fun deleteCropFiles(snapshotEntries: List<ChapterLookupEntry>) {
        val dir = cropCacheDir() ?: return
        scope.launch {
            val uris = snapshotEntries.mapNotNull { it.croppedPanelUri.takeIf(String::isNotBlank) }.toSet()
            if (uris.isEmpty()) return@launch
            dir.listFiles()?.forEach { file ->
                val matches = uris.any { it.endsWith(file.name) }
                if (matches) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun cleanup() {
        scope.cancel()
        sweepCropCacheDir()
    }

    private fun cropCacheDir(): File? {
        val app = context ?: return null
        return File(app.cacheDir, CROP_DIR_NAME)
    }

    private fun sweepCropCacheDir() {
        val dir = cropCacheDir() ?: return
        runCatching {
            if (dir.exists()) {
                dir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    companion object {
        internal const val CROP_DIR_NAME = "jl_recap_crops"
        internal const val CROP_WAIT_TIMEOUT_MS = 1_500L
        private const val CONTEXT_MARGIN_RATIO = 0.20f
        private const val MAX_CROP_EDGE_PX = 1080
        private const val JPEG_QUALITY = 85

        fun lookupKey(expression: String, reading: String): String = "$expression|$reading"

        private fun defaultCropPanelToUri(
            context: Application?,
            chapterId: Long,
            key: String,
            page: ReaderPage?,
            boundingBox: OcrBoundingBox?,
            fallbackPageUri: () -> Uri?,
        ): String? {
            if (boundingBox == null || page?.stream == null || context == null) {
                return fallbackPageUri()?.toString()
            }

            val streamProvider = page.stream ?: return fallbackPageUri()?.toString()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            streamProvider().use { BitmapFactory.decodeStream(it, null, bounds) }
            val imgWidth = bounds.outWidth
            val imgHeight = bounds.outHeight
            if (imgWidth <= 0 || imgHeight <= 0) {
                return fallbackPageUri()?.toString()
            }

            val paddedLeft = (boundingBox.left - CONTEXT_MARGIN_RATIO).coerceIn(0f, 1f)
            val paddedTop = (boundingBox.top - CONTEXT_MARGIN_RATIO).coerceIn(0f, 1f)
            val paddedRight = (boundingBox.right + CONTEXT_MARGIN_RATIO).coerceIn(0f, 1f)
            val paddedBottom = (boundingBox.bottom + CONTEXT_MARGIN_RATIO).coerceIn(0f, 1f)

            val sourceRect = Rect(
                (paddedLeft * imgWidth).roundToInt().coerceIn(0, imgWidth - 1),
                (paddedTop * imgHeight).roundToInt().coerceIn(0, imgHeight - 1),
                (paddedRight * imgWidth).roundToInt().coerceIn(1, imgWidth),
                (paddedBottom * imgHeight).roundToInt().coerceIn(1, imgHeight),
            )
            if (sourceRect.width() <= 0 || sourceRect.height() <= 0) {
                return fallbackPageUri()?.toString()
            }

            val cropped = streamProvider().use { decodeArchiveBitmapRegion(it, sourceRect) }
                ?: streamProvider().use { stream ->
                    val full = decodeArchiveBitmap(stream) ?: return@use null
                    try {
                        Bitmap.createBitmap(
                            full,
                            sourceRect.left.coerceIn(0, full.width - 1),
                            sourceRect.top.coerceIn(0, full.height - 1),
                            sourceRect.width().coerceAtMost(full.width - sourceRect.left.coerceIn(0, full.width - 1)),
                            sourceRect.height().coerceAtMost(full.height - sourceRect.top.coerceIn(0, full.height - 1)),
                        )
                    } finally {
                        if (!full.isRecycled) full.recycle()
                    }
                }
                ?: return fallbackPageUri()?.toString()

            val finalBitmap = downscaleIfNeeded(cropped)
            return try {
                val dir = File(context.cacheDir, CROP_DIR_NAME).apply { mkdirs() }
                val file = File(dir, "${chapterId}_${key.hashCode().toUInt()}_${System.currentTimeMillis()}.jpg")
                FileOutputStream(file).use { out ->
                    finalBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                }
                file.getUriCompat(context).toString()
            } finally {
                if (finalBitmap !== cropped && !finalBitmap.isRecycled) {
                    finalBitmap.recycle()
                }
                if (!cropped.isRecycled) {
                    cropped.recycle()
                }
            }
        }

        private fun downscaleIfNeeded(bitmap: Bitmap): Bitmap {
            val maxEdge = max(bitmap.width, bitmap.height)
            if (maxEdge <= MAX_CROP_EDGE_PX) return bitmap
            val scale = MAX_CROP_EDGE_PX.toFloat() / maxEdge.toFloat()
            val targetW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        }
    }
}
