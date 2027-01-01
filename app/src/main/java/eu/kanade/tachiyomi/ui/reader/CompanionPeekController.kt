package eu.kanade.tachiyomi.ui.reader

import android.app.Application
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.companion.interactor.ResolveCompanionChapter
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.ocr.decodeImageDecoderBitmap
import eu.kanade.tachiyomi.data.ocr.decodeImageDecoderBounds
import eu.kanade.tachiyomi.ui.reader.loader.ChapterLoader
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerViewer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.domain.companion.repository.CompanionMangaRepository
import mihon.domain.companion.service.JapaneseLearningPreferences
import mihon.domain.companion.service.PerceptualHasher
import okio.Buffer
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.LocalSource

data class CompanionPeekState(
    val isAvailable: Boolean = false,
    val isPeeking: Boolean = false,
    val pageOffset: Int = 0,
    val activePage: ReaderPage? = null,
    val companionChapterId: Long? = null,
    val targetEnIndex: Int = 0,
    val isOutOfBounds: Boolean = false,
    val totalEnPages: Int = 0,
)

class CompanionPeekController(
    private val context: Application,
    private val resolveCompanionChapter: ResolveCompanionChapter,
    private val companionMangaRepository: CompanionMangaRepository,
    private val japaneseLearningPreferences: JapaneseLearningPreferences,
    private val basePreferences: BasePreferences,
    private val getChapter: GetChapter,
    private val sourceManager: SourceManager,
    private val downloadManager: DownloadManager,
    private val downloadProvider: DownloadProvider,
    private val chapterCache: ChapterCache,
    private val appScope: CoroutineScope,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(CompanionPeekState())
    val state: StateFlow<CompanionPeekState> = _state.asStateFlow()

    private val bitmapCache = LruCache<Pair<Long, Int>, ImageBitmap>(12)

    private var loadJob: Job? = null
    private var alignJob: Job? = null
    private var sessionGeneration: Long = 0L
    private var activeCompanionChapter: ReaderChapter? = null
    private var activeEnPages: List<ReaderPage> = emptyList()
    private var activePrimaryChapterId: Long? = null
    private var activeCompanionChapterId: Long? = null
    private var currentJpPageIndex: Int = 0

    fun getCachedBitmap(chapterId: Long, pageIndex: Int): ImageBitmap? {
        return bitmapCache.get(chapterId to pageIndex)
    }

    fun putCachedBitmap(chapterId: Long, pageIndex: Int, bitmap: ImageBitmap) {
        bitmapCache.put(chapterId to pageIndex, bitmap)
    }

    fun onChapterOrViewerChanged(
        primaryManga: Manga?,
        primaryReaderChapter: ReaderChapter?,
        viewer: Viewer?,
    ) {
        releaseActiveCompanion()

        if (primaryManga == null || primaryReaderChapter == null || viewer !is PagerViewer) {
            return
        }
        if (!japaneseLearningPreferences.bilingualPeekEnabled().get()) {
            return
        }

        val primaryChapterId = primaryReaderChapter.chapter.id ?: return
        val generation = sessionGeneration
        loadJob = scope.launch {
            try {
                val primaryChapter = getChapter.await(primaryChapterId) ?: return@launch
                val resolved = resolveCompanionChapter.await(primaryManga, primaryChapter) ?: return@launch

                val companionManga = resolved.companionManga
                val companionChapter = resolved.companionChapter
                val companionSource = sourceManager.getOrStub(companionManga.source)
                val primarySource = sourceManager.getOrStub(primaryManga.source)

                val isCompanionDownloaded = downloadManager.isChapterDownloaded(
                    chapterName = companionChapter.name,
                    chapterScanlator = companionChapter.scanlator,
                    chapterUrl = companionChapter.url,
                    mangaTitle = companionManga.title,
                    sourceId = companionManga.source,
                )
                if (basePreferences.downloadedOnly.get() && companionSource !is LocalSource && !isCompanionDownloaded) {
                    return@launch
                }

                val companionReaderChapter = ReaderChapter(companionChapter)
                val loader = ChapterLoader(
                    context = context,
                    downloadManager = downloadManager,
                    downloadProvider = downloadProvider,
                    chapterCache = chapterCache,
                    appScope = appScope,
                    canLoadAhead = { false },
                    manga = companionManga,
                    source = companionSource,
                )
                loader.loadChapter(companionReaderChapter)

                if (generation != sessionGeneration) return@launch

                val loadedState = companionReaderChapter.state as? ReaderChapter.State.Loaded ?: return@launch
                companionReaderChapter.ref()

                activeCompanionChapter = companionReaderChapter
                activeEnPages = loadedState.pages
                activePrimaryChapterId = primaryChapter.id
                activeCompanionChapterId = companionChapter.id

                updateActivePage(
                    jpPageIndex = currentJpPageIndex,
                    pageOffset = resolved.pageOffset,
                    isAvailable = true,
                )

                val isPrimaryLocalOrDownloaded = primarySource is LocalSource || downloadManager.isChapterDownloaded(
                    chapterName = primaryChapter.name,
                    chapterScanlator = primaryChapter.scanlator,
                    chapterUrl = primaryChapter.url,
                    mangaTitle = primaryManga.title,
                    sourceId = primaryManga.source,
                )
                val isCompanionLocalOrDownloaded = companionSource is LocalSource || isCompanionDownloaded
                if (
                    japaneseLearningPreferences.autoAlignPagesEnabled().get() &&
                    !resolved.hasSavedOffset &&
                    isPrimaryLocalOrDownloaded &&
                    isCompanionLocalOrDownloaded
                ) {
                    val primaryLoaded = primaryReaderChapter.state as? ReaderChapter.State.Loaded
                    if (primaryLoaded != null) {
                        launchAutoAlignment(
                            generation = generation,
                            primaryChapter = primaryReaderChapter,
                            primaryPages = primaryLoaded.pages,
                            companionChapter = companionReaderChapter,
                            companionPages = loadedState.pages,
                            primaryChapterId = primaryChapter.id,
                            companionChapterId = companionChapter.id,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.WARN, e) { "Companion chapter load failed" }
            }
        }
    }

    fun onPageSelected(page: ReaderPage) {
        if (page is InsertPage) return
        currentJpPageIndex = page.index
        if (_state.value.isAvailable) {
            updateActivePage(
                jpPageIndex = currentJpPageIndex,
                pageOffset = _state.value.pageOffset,
                isAvailable = true,
            )
        }
    }

    fun setPeeking(peeking: Boolean) {
        if (!_state.value.isAvailable && peeking) return
        _state.update { it.copy(isPeeking = peeking) }
    }

    fun togglePeeking() {
        if (!_state.value.isAvailable) return
        _state.update { it.copy(isPeeking = !it.isPeeking) }
    }

    fun adjustOffset(delta: Int) {
        if (!_state.value.isAvailable) return
        alignJob?.cancel()
        alignJob = null
        val generation = sessionGeneration
        val newOffset = _state.value.pageOffset + delta
        updateActivePage(
            jpPageIndex = currentJpPageIndex,
            pageOffset = newOffset,
            isAvailable = true,
        )
        val primaryId = activePrimaryChapterId ?: return
        val companionId = activeCompanionChapterId ?: return
        scope.launch {
            if (generation != sessionGeneration) return@launch
            companionMangaRepository.setPageOffset(primaryId, companionId, newOffset)
        }
    }

    fun close() {
        releaseActiveCompanion()
        scope.cancel()
    }

    private fun updateActivePage(
        jpPageIndex: Int,
        pageOffset: Int,
        isAvailable: Boolean,
    ) {
        val pages = activeEnPages
        val targetEnIndex = jpPageIndex + pageOffset
        val isOutOfBounds = targetEnIndex !in pages.indices
        val activePage = if (isOutOfBounds) null else pages[targetEnIndex]

        _state.update {
            it.copy(
                isAvailable = isAvailable,
                pageOffset = pageOffset,
                activePage = activePage,
                companionChapterId = activeCompanionChapterId,
                targetEnIndex = targetEnIndex,
                isOutOfBounds = isOutOfBounds,
                totalEnPages = pages.size,
            )
        }

        val pageLoader = activeCompanionChapter?.pageLoader ?: return
        if (pages.isEmpty()) return

        val clampedCenter = targetEnIndex.coerceIn(0, pages.lastIndex)
        val precacheIndices = listOf(clampedCenter, clampedCenter + 1, clampedCenter - 1)
            .filter { it in pages.indices }
            .distinct()

        scope.launch {
            precacheIndices.forEach { idx ->
                runCatching { pageLoader.loadPage(pages[idx]) }
            }
        }
    }

    private fun launchAutoAlignment(
        generation: Long,
        primaryChapter: ReaderChapter,
        primaryPages: List<ReaderPage>,
        companionChapter: ReaderChapter,
        companionPages: List<ReaderPage>,
        primaryChapterId: Long,
        companionChapterId: Long,
    ) {
        val jpLoader = primaryChapter.pageLoader ?: return
        val enLoader = companionChapter.pageLoader ?: return

        val jpSampleCount = minOf(AUTO_ALIGN_MAX_JP_PAGES, primaryPages.size)
        val enSampleCount = minOf(jpSampleCount + AUTO_ALIGN_MAX_POSITIVE_OFFSET, companionPages.size)
        if (jpSampleCount < PerceptualHasher.MIN_VALID_PAIRS || enSampleCount < PerceptualHasher.MIN_VALID_PAIRS) {
            return
        }

        alignJob?.cancel()
        alignJob = scope.launch {
            try {
                val jpHashes = (0 until jpSampleCount).map { idx ->
                    if (generation != sessionGeneration) return@launch
                    computePageDHash(primaryPages[idx], jpLoader)
                }
                val enHashes = (0 until enSampleCount).map { idx ->
                    if (generation != sessionGeneration) return@launch
                    computePageDHash(companionPages[idx], enLoader)
                }

                val alignment = withContext(Dispatchers.Default) {
                    PerceptualHasher.findBestPageOffset(jpHashes, enHashes)
                }
                if (generation != sessionGeneration) return@launch

                val resolvedOffset = alignment?.offset ?: 0
                companionMangaRepository.setPageOffset(primaryChapterId, companionChapterId, resolvedOffset)

                if (alignment != null && generation == sessionGeneration && _state.value.isAvailable) {
                    logcat(LogPriority.INFO) {
                        "dHash auto-align applied offset=$resolvedOffset (meanDist=${alignment.meanDistance}, pairs=${alignment.pairCount})"
                    }
                    updateActivePage(
                        jpPageIndex = currentJpPageIndex,
                        pageOffset = resolvedOffset,
                        isAvailable = true,
                    )
                } else {
                    logcat(LogPriority.INFO) { "dHash auto-align found no confident match; persisted 0" }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.WARN, e) { "dHash auto-align failed" }
            }
        }
    }

    private suspend fun computePageDHash(
        page: ReaderPage,
        loader: eu.kanade.tachiyomi.ui.reader.loader.PageLoader,
    ): Long? {
        runCatching { loader.loadPage(page) }.getOrNull() ?: return null
        val streamFn = page.stream ?: return null
        val bytes = runCatching {
            streamFn().use { input -> Buffer().readFrom(input).readByteArray() }
        }.getOrNull() ?: return null

        val bounds = bytes.inputStream().use { decodeImageDecoderBounds(it) } ?: return null
        val maxSide = maxOf(bounds.width, bounds.height)
        val sampleSize = if (maxSide > 256) (maxSide / 256).coerceAtLeast(1) else 1
        val decoded = bytes.inputStream().use { decodeImageDecoderBitmap(it, sampleSize) } ?: return null
        val scaled = try {
            Bitmap.createScaledBitmap(
                decoded,
                PerceptualHasher.HASH_WIDTH,
                PerceptualHasher.HASH_HEIGHT,
                true,
            )
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }

        return try {
            val w = scaled.width
            val h = scaled.height
            val pixels = IntArray(w * h)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)
            withContext(Dispatchers.Default) {
                PerceptualHasher.dHash64(pixels, w, h)
            }
        } finally {
            if (!scaled.isRecycled) scaled.recycle()
        }
    }

    private fun releaseActiveCompanion() {
        sessionGeneration++
        alignJob?.cancel()
        alignJob = null
        loadJob?.cancel()
        loadJob = null
        val prev = activeCompanionChapter
        activeCompanionChapter = null
        activeEnPages = emptyList()
        activePrimaryChapterId = null
        activeCompanionChapterId = null
        bitmapCache.evictAll()
        _state.value = CompanionPeekState()
        prev?.unref()
    }

    companion object {
        private const val AUTO_ALIGN_MAX_JP_PAGES = 8
        private const val AUTO_ALIGN_MAX_POSITIVE_OFFSET = 5
    }
}
