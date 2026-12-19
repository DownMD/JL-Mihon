package eu.kanade.tachiyomi.ui.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.util.ocr.toOcrImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.domain.companion.service.JapaneseLearningPreferences
import mihon.domain.ocr.exception.OcrException
import mihon.domain.ocr.interactor.GetCachedPageOcr
import mihon.domain.ocr.interactor.ScanPageOcr
import mihon.domain.ocr.model.OcrImage
import mihon.domain.ocr.model.OcrScanPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.source.local.LocalSource
import java.io.IOException

class ReaderPreOcrController(
    private val japaneseLearningPreferences: JapaneseLearningPreferences,
    private val getCachedPageOcr: GetCachedPageOcr,
    private val scanPageOcr: ScanPageOcr,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val decodePageImage: suspend (ReaderPage) -> OcrImage? = { page ->
        defaultDecodePageImage(page, ioDispatcher)
    },
) {
    private val jobsMutex = Mutex()
    private val decodeScanMutex = Mutex()
    private val activeJobs = mutableMapOf<Pair<Long, Int>, Job>()

    private var scheduleJob: Job? = null

    @Volatile
    private var disabledForSession: Boolean = false

    @Volatile
    private var transientCooldownUntilMs: Long = 0L

    fun onPageSelected(page: ReaderPage, source: Source?) {
        if (page is InsertPage) return
        if (!japaneseLearningPreferences.backgroundPreOcrEnabled().get()) {
            cancelAllJobs()
            return
        }
        if (disabledForSession) return
        if (clockMs() < transientCooldownUntilMs) return
        if (!isEligibleSource(source)) {
            cancelAllJobs()
            return
        }

        val chapterId = page.chapter.chapter.id ?: return
        val pages = page.chapter.pages ?: return
        val currentListIndex = pages.indexOf(page).takeIf { it >= 0 } ?: page.index

        val targets = listOf(currentListIndex + 1, currentListIndex + 2)
            .mapNotNull { idx -> pages.getOrNull(idx) }
            .filter { it !is InsertPage }
        val targetKeys = targets.map { chapterId to it.index }.toSet()

        scheduleJob?.cancel()
        scheduleJob = scope.launch {
            cancelOutsideWindow(targetKeys)
            if (targets.isEmpty()) return@launch

            delay(DEBOUNCE_MS)

            for (targetPage in targets) {
                val key = chapterId to targetPage.index
                jobsMutex.withLock {
                    val existing = activeJobs[key]
                    if (existing != null && existing.isActive) {
                        return@withLock
                    }
                    activeJobs[key] = scope.launch {
                        try {
                            preScanPage(chapterId, targetPage)
                        } finally {
                            jobsMutex.withLock {
                                activeJobs.remove(key)
                            }
                        }
                    }
                }
            }
        }
    }

    fun cleanup() {
        scheduleJob?.cancel()
        scheduleJob = null
        scope.cancel()
    }

    private fun isEligibleSource(source: Source?): Boolean {
        if (source == null) return false
        return source is LocalSource || source.lang == "ja"
    }

    private fun cancelAllJobs() {
        scheduleJob?.cancel()
        scheduleJob = null
        scope.launch {
            jobsMutex.withLock {
                activeJobs.values.forEach { it.cancel() }
                activeJobs.clear()
            }
        }
    }

    private suspend fun cancelOutsideWindow(targetKeys: Set<Pair<Long, Int>>) {
        jobsMutex.withLock {
            val toRemove = activeJobs.keys.filter { it !in targetKeys }
            for (key in toRemove) {
                activeJobs.remove(key)?.cancel()
            }
        }
    }

    private suspend fun preScanPage(chapterId: Long, targetPage: ReaderPage) {
        if (disabledForSession || clockMs() < transientCooldownUntilMs) return

        try {
            if (getCachedPageOcr.await(chapterId, targetPage.index) != null) {
                return
            }

            if (targetPage.status == Page.State.Queue) {
                targetPage.chapter.pageLoader?.loadPage(targetPage)
            }

            val readyState = withTimeoutOrNull(PAGE_READY_TIMEOUT_MS) {
                targetPage.statusFlow.first { state ->
                    state == Page.State.Ready || state is Page.State.Error
                }
            }
            if (readyState != Page.State.Ready) {
                return
            }

            decodeScanMutex.withLock {
                if (disabledForSession || clockMs() < transientCooldownUntilMs) return
                if (getCachedPageOcr.await(chapterId, targetPage.index) != null) return

                val ocrImage = decodePageImage(targetPage) ?: return
                scanPageOcr.await(
                    chapterId = chapterId,
                    pageIndex = targetPage.index,
                    image = ocrImage,
                    priority = OcrScanPriority.LOW,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OcrException.DetectionUnavailable) {
            disabledForSession = true
            logcat(LogPriority.DEBUG, e) { "Pre-OCR disabled for session: local detection unavailable" }
        } catch (e: OcrException.InitializationError) {
            disabledForSession = true
            logcat(LogPriority.DEBUG, e) { "Pre-OCR disabled for session: OCR initialization failed" }
        } catch (e: OcrException.ConnectionError) {
            transientCooldownUntilMs = clockMs() + TRANSIENT_COOLDOWN_MS
            logcat(LogPriority.DEBUG, e) { "Pre-OCR paused after connection failure" }
        } catch (e: OutOfMemoryError) {
            transientCooldownUntilMs = clockMs() + TRANSIENT_COOLDOWN_MS
            logcat(LogPriority.DEBUG, e) { "Pre-OCR paused after OOM" }
        } catch (e: IOException) {
            logcat(LogPriority.DEBUG, e) { "Pre-OCR skipped page ${targetPage.index} due to I/O error" }
        } catch (e: Throwable) {
            logcat(LogPriority.DEBUG, e) { "Pre-OCR failed for page ${targetPage.index}" }
        }
    }

    companion object {
        internal const val DEBOUNCE_MS = 250L
        internal const val PAGE_READY_TIMEOUT_MS = 15_000L
        internal const val TRANSIENT_COOLDOWN_MS = 30_000L

        private suspend fun defaultDecodePageImage(
            page: ReaderPage,
            ioDispatcher: CoroutineDispatcher,
        ): OcrImage? = withContext(ioDispatcher) {
            val streamProvider = page.stream ?: return@withContext null
            val bitmap = streamProvider().use { stream ->
                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeStream(stream, null, options)
            } ?: return@withContext null
            try {
                bitmap.toOcrImage()
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
            }
        }
    }
}
