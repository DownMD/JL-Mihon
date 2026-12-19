package eu.kanade.tachiyomi.ui.reader

import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mihon.domain.companion.service.JapaneseLearningPreferences
import mihon.domain.ocr.exception.OcrException
import mihon.domain.ocr.interactor.GetCachedPageOcr
import mihon.domain.ocr.interactor.ScanPageOcr
import mihon.domain.ocr.model.OcrImage
import mihon.domain.ocr.model.OcrModel
import mihon.domain.ocr.model.OcrPageResult
import mihon.domain.ocr.model.OcrScanPriority
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.source.local.LocalSource

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderPreOcrControllerTest {

    private lateinit var preferences: JapaneseLearningPreferences
    private lateinit var enabledPref: Preference<Boolean>
    private lateinit var getCachedPageOcr: GetCachedPageOcr
    private lateinit var scanPageOcr: ScanPageOcr

    private val jaSource = mockk<Source> { every { lang } returns "ja" }
    private val enSource = mockk<Source> { every { lang } returns "en" }
    private val allSource = mockk<Source> { every { lang } returns "all" }
    private val localSource = mockk<LocalSource> { every { lang } returns "other" }

    private val fakeImage = OcrImage(width = 1, height = 1, pixels = intArrayOf(0))

    @BeforeEach
    fun setUp() {
        enabledPref = mockk { every { get() } returns true }
        preferences = mockk { every { backgroundPreOcrEnabled() } returns enabledPref }
        getCachedPageOcr = mockk()
        scanPageOcr = mockk()

        coEvery { getCachedPageOcr.await(any(), any()) } returns null
        coEvery { scanPageOcr.await(any(), any(), any(), any()) } answers {
            OcrPageResult(
                chapterId = firstArg(),
                pageIndex = secondArg(),
                ocrModel = OcrModel.GLENS,
                imageWidth = 1,
                imageHeight = 1,
                regions = emptyList(),
            )
        }
    }

    private fun buildChapterPages(chapterId: Long, count: Int): List<ReaderPage> {
        val dbChapter = ChapterImpl().apply { id = chapterId }
        val readerChapter = ReaderChapter(dbChapter)
        val pages = (0 until count).map { idx ->
            ReaderPage(idx).apply {
                chapter = readerChapter
                status = Page.State.Ready
            }
        }
        readerChapter.state = ReaderChapter.State.Loaded(pages)
        return pages
    }

    private fun TestScope.createController(
        clockMs: () -> Long = { System.currentTimeMillis() },
    ): ReaderPreOcrController {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return ReaderPreOcrController(
            japaneseLearningPreferences = preferences,
            getCachedPageOcr = getCachedPageOcr,
            scanPageOcr = scanPageOcr,
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            ioDispatcher = dispatcher,
            clockMs = clockMs,
            decodePageImage = { fakeImage },
        )
    }

    @Test
    fun `scans N+1 and N+2 at LOW priority for ja and LocalSource`() = runTest {
        val controller = createController()
        try {
            val pages = buildChapterPages(chapterId = 10L, count = 5)
            controller.onPageSelected(pages[0], jaSource)
            advanceTimeBy(ReaderPreOcrController.DEBOUNCE_MS + 10)
            advanceUntilIdle()

            coVerify(exactly = 1) { scanPageOcr.await(10L, 1, fakeImage, OcrScanPriority.LOW) }
            coVerify(exactly = 1) { scanPageOcr.await(10L, 2, fakeImage, OcrScanPriority.LOW) }
            coVerify(exactly = 0) { scanPageOcr.await(10L, 0, any(), any()) }

            val localPages = buildChapterPages(chapterId = 11L, count = 4)
            controller.onPageSelected(localPages[0], localSource)
            advanceTimeBy(ReaderPreOcrController.DEBOUNCE_MS + 10)
            advanceUntilIdle()

            coVerify(exactly = 1) { scanPageOcr.await(11L, 1, fakeImage, OcrScanPriority.LOW) }
            coVerify(exactly = 1) { scanPageOcr.await(11L, 2, fakeImage, OcrScanPriority.LOW) }
        } finally {
            controller.cleanup()
        }
    }

    @Test
    fun `skips en, all, null sources, and disabled preference`() = runTest {
        val controller = createController()
        try {
            val pages = buildChapterPages(chapterId = 20L, count = 5)
            controller.onPageSelected(pages[0], enSource)
            controller.onPageSelected(pages[0], allSource)
            controller.onPageSelected(pages[0], null)
            advanceTimeBy(ReaderPreOcrController.DEBOUNCE_MS + 10)
            advanceUntilIdle()

            coVerify(exactly = 0) { scanPageOcr.await(any(), any(), any(), any()) }

            every { enabledPref.get() } returns false
            controller.onPageSelected(pages[0], jaSource)
            advanceTimeBy(ReaderPreOcrController.DEBOUNCE_MS + 10)
            advanceUntilIdle()

            coVerify(exactly = 0) { scanPageOcr.await(any(), any(), any(), any()) }
        } finally {
            controller.cleanup()
        }
    }

    @Test
    fun `skips already cached pages`() = runTest {
        coEvery { getCachedPageOcr.await(30L, 1) } returns OcrPageResult(
            chapterId = 30L,
            pageIndex = 1,
            ocrModel = OcrModel.GLENS,
            imageWidth = 1,
            imageHeight = 1,
            regions = emptyList(),
        )

        val controller = createController()
        try {
            val pages = buildChapterPages(chapterId = 30L, count = 5)
            controller.onPageSelected(pages[0], jaSource)
            advanceTimeBy(ReaderPreOcrController.DEBOUNCE_MS + 10)
            advanceUntilIdle()

            coVerify(exactly = 0) { scanPageOcr.await(30L, 1, any(), any()) }
            coVerify(exactly = 1) { scanPageOcr.await(30L, 2, fakeImage, OcrScanPriority.LOW) }
        } finally {
            controller.cleanup()
        }
    }

    @Test
    fun `preserves in-flight N+2 scan when advancing from N to N+1`() = runTest {
        val page2Started = CompletableDeferred<Unit>()
        val releasePage2 = CompletableDeferred<Unit>()
        var page2ScanCount = 0

        coEvery { scanPageOcr.await(40L, 2, any(), any()) } coAnswers {
            page2ScanCount++
            page2Started.complete(Unit)
            releasePage2.await()
            OcrPageResult(40L, 2, OcrModel.GLENS, 1, 1, emptyList())
        }

        val controller = createController()
        try {
            val pages = buildChapterPages(chapterId = 40L, count = 6)
            controller.onPageSelected(pages[0], jaSource)
            advanceTimeBy(ReaderPreOcrController.DEBOUNCE_MS + 10)
            runCurrent()
            page2Started.await()

            // Advance from page 0 to page 1: page 2 remains inside {2, 3} window
            controller.onPageSelected(pages[1], jaSource)
            advanceTimeBy(ReaderPreOcrController.DEBOUNCE_MS + 10)
            runCurrent()
            releasePage2.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, page2ScanCount)
            coVerify(exactly = 1) { scanPageOcr.await(40L, 3, fakeImage, OcrScanPriority.LOW) }
        } finally {
            controller.cleanup()
        }
    }

    @Test
    fun `trips disabledForSession on DetectionUnavailable and pauses for cooldown on ConnectionError`() = runTest {
        var nowMs = 1_000L

        coEvery { scanPageOcr.await(50L, any(), any(), any()) } throws
            OcrException.ConnectionError(RuntimeException("offline"))

        val controller = createController(clockMs = { nowMs })
        try {
            val pages = buildChapterPages(chapterId = 50L, count = 6)
            controller.onPageSelected(pages[0], jaSource)
            advanceTimeBy(ReaderPreOcrController.DEBOUNCE_MS + 10)
            advanceUntilIdle()

            // First page hits ConnectionError, second is skipped due to cooldown
            coVerify(exactly = 1) { scanPageOcr.await(50L, any(), any(), any()) }

            // Advance past cooldown and throw DetectionUnavailable
            nowMs += ReaderPreOcrController.TRANSIENT_COOLDOWN_MS + 1
            coEvery { scanPageOcr.await(50L, any(), any(), any()) } throws OcrException.DetectionUnavailable()

            controller.onPageSelected(pages[1], jaSource)
            advanceTimeBy(ReaderPreOcrController.DEBOUNCE_MS + 10)
            advanceUntilIdle()

            coVerify(exactly = 2) { scanPageOcr.await(50L, any(), any(), any()) }

            // Even after another cooldown, disabledForSession prevents further calls
            nowMs += ReaderPreOcrController.TRANSIENT_COOLDOWN_MS + 1
            controller.onPageSelected(pages[2], jaSource)
            advanceTimeBy(ReaderPreOcrController.DEBOUNCE_MS + 10)
            advanceUntilIdle()

            coVerify(exactly = 2) { scanPageOcr.await(50L, any(), any(), any()) }
        } finally {
            controller.cleanup()
        }
    }
}
