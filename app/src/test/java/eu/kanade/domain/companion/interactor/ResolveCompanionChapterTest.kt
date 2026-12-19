package eu.kanade.domain.companion.interactor

import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.source.Source
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import mihon.domain.companion.repository.CompanionMangaRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager

class ResolveCompanionChapterTest {

    private lateinit var companionRepo: CompanionMangaRepository
    private lateinit var getManga: GetManga
    private lateinit var getFavorites: GetFavorites
    private lateinit var getChaptersByMangaId: GetChaptersByMangaId
    private lateinit var sourceManager: SourceManager
    private lateinit var downloadManager: DownloadManager
    private lateinit var interactor: ResolveCompanionChapter

    private val jaSource = mockk<Source> { every { lang } returns "ja" }
    private val enSource = mockk<Source> { every { lang } returns "en" }

    private val jpManga = Manga.create().copy(id = 1L, source = 100L, url = "/manga/uuid-1", title = "Raw Manga")
    private val enManga = Manga.create().copy(id = 2L, source = 200L, url = "/manga/uuid-1", title = "EN Manga")
    private val enMangaManual = Manga.create().copy(id = 3L, source = 200L, url = "/manga/other", title = "Manual EN")

    @BeforeEach
    fun setUp() {
        companionRepo = mockk()
        getManga = mockk()
        getFavorites = mockk()
        getChaptersByMangaId = mockk()
        sourceManager = mockk()
        downloadManager = mockk()

        every { sourceManager.get(100L) } returns jaSource
        every { sourceManager.get(200L) } returns enSource
        every { downloadManager.isChapterDownloaded(any(), any(), any(), any(), any(), any()) } returns false

        interactor = ResolveCompanionChapter(
            companionMangaRepository = companionRepo,
            getManga = getManga,
            getFavorites = getFavorites,
            getChaptersByMangaId = getChaptersByMangaId,
            sourceManager = sourceManager,
            downloadManager = downloadManager,
        )
    }

    @Test
    fun `explicit companion link takes precedence over auto-pairing`() = runTest {
        val jpChapter = Chapter.create().copy(id = 10L, mangaId = 1L, chapterNumber = 12.0)
        val enChapter = Chapter.create().copy(id = 30L, mangaId = 3L, chapterNumber = 12.0, dateUpload = 1000L)

        coEvery { companionRepo.getCompanionMangaId(1L) } returns 3L
        coEvery { getManga.await(3L) } returns enMangaManual
        coEvery { getChaptersByMangaId.await(3L) } returns listOf(enChapter)
        coEvery { companionRepo.getPageOffsetOrNull(10L, 30L) } returns 2

        val result = interactor.await(jpManga, jpChapter)

        result?.companionManga shouldBe enMangaManual
        result?.companionChapter shouldBe enChapter
        result?.pageOffset shouldBe 2
        result?.isAutoPaired shouldBe false
    }

    @Test
    fun `auto-pairing matches same-url en favorite when primary source is ja`() = runTest {
        val jpChapter = Chapter.create().copy(id = 10L, mangaId = 1L, chapterNumber = 5.5)
        val enChapter = Chapter.create().copy(id = 20L, mangaId = 2L, chapterNumber = 5.50001)

        coEvery { companionRepo.getCompanionMangaId(1L) } returns null
        coEvery { getFavorites.await() } returns listOf(jpManga, enManga)
        coEvery { getChaptersByMangaId.await(2L) } returns listOf(enChapter)
        coEvery { companionRepo.getPageOffsetOrNull(10L, 20L) } returns -1

        val result = interactor.await(jpManga, jpChapter)

        result?.companionManga shouldBe enManga
        result?.companionChapter shouldBe enChapter
        result?.pageOffset shouldBe -1
        result?.isAutoPaired shouldBe true
    }

    @Test
    fun `auto-pairing does not trigger when primary source is not ja`() = runTest {
        val enPrimary = enManga.copy(id = 99L)
        val jpChapter = Chapter.create().copy(id = 10L, mangaId = 99L, chapterNumber = 1.0)

        coEvery { companionRepo.getCompanionMangaId(99L) } returns null

        val result = interactor.await(enPrimary, jpChapter)

        result shouldBe null
    }

    @Test
    fun `unrecognized chapter number returns null`() = runTest {
        val jpChapter = Chapter.create().copy(id = 10L, mangaId = 1L, chapterNumber = -1.0)

        val result = interactor.await(jpManga, jpChapter)

        result shouldBe null
    }

    @Test
    fun `prefers downloaded chapter over newer non-downloaded chapter`() = runTest {
        val jpChapter = Chapter.create().copy(id = 10L, mangaId = 1L, chapterNumber = 7.0)
        val downloadedOlder = Chapter.create().copy(
            id = 21L,
            mangaId = 2L,
            name = "Ch 7 A",
            chapterNumber = 7.0,
            dateUpload = 100L,
        )
        val newerRemote = Chapter.create().copy(
            id = 22L,
            mangaId = 2L,
            name = "Ch 7 B",
            chapterNumber = 7.0,
            dateUpload = 999L,
        )

        coEvery { companionRepo.getCompanionMangaId(1L) } returns 2L
        coEvery { getManga.await(2L) } returns enManga
        coEvery { getChaptersByMangaId.await(2L) } returns listOf(newerRemote, downloadedOlder)
        coEvery { companionRepo.getPageOffsetOrNull(10L, 21L) } returns 0
        every {
            downloadManager.isChapterDownloaded("Ch 7 A", any(), any(), "EN Manga", 200L, false)
        } returns true

        val result = interactor.await(jpManga, jpChapter)

        result?.companionChapter shouldBe downloadedOlder
    }
}
