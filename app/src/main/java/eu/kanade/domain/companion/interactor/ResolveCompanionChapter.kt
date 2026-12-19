package eu.kanade.domain.companion.interactor

import eu.kanade.tachiyomi.data.download.DownloadManager
import mihon.domain.companion.model.ResolvedCompanionChapter
import mihon.domain.companion.repository.CompanionMangaRepository
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import kotlin.math.abs

class ResolveCompanionChapter(
    private val companionMangaRepository: CompanionMangaRepository,
    private val getManga: GetManga,
    private val getFavorites: GetFavorites,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val sourceManager: SourceManager,
    private val downloadManager: DownloadManager,
) {

    suspend fun await(primaryManga: Manga, primaryChapter: Chapter): ResolvedCompanionChapter? {
        if (!primaryChapter.isRecognizedNumber) return null

        val explicitCompanionId = companionMangaRepository.getCompanionMangaId(primaryManga.id)
        val (companionManga, isAutoPaired) = if (explicitCompanionId != null) {
            val manga = getManga.await(explicitCompanionId) ?: return null
            manga to false
        } else {
            val primaryLang = sourceManager.get(primaryManga.source)?.lang
            if (primaryLang != "ja") return null

            val autoManga = getFavorites.await().firstOrNull { candidate ->
                candidate.id != primaryManga.id &&
                    candidate.url == primaryManga.url &&
                    sourceManager.get(candidate.source)?.lang == "en"
            } ?: return null
            autoManga to true
        }

        val matchingChapters = getChaptersByMangaId.await(companionManga.id)
            .filter { candidate ->
                candidate.isRecognizedNumber &&
                    abs(candidate.chapterNumber - primaryChapter.chapterNumber) < CHAPTER_NUMBER_EPSILON
            }

        if (matchingChapters.isEmpty()) return null

        val companionChapter = matchingChapters.sortedWith(
            compareByDescending<Chapter> { chapter ->
                downloadManager.isChapterDownloaded(
                    chapterName = chapter.name,
                    chapterScanlator = chapter.scanlator,
                    chapterUrl = chapter.url,
                    mangaTitle = companionManga.title,
                    sourceId = companionManga.source,
                    skipCache = false,
                )
            }.thenByDescending { it.dateUpload },
        ).first()

        val savedOffset = companionMangaRepository.getPageOffsetOrNull(
            primaryChapterId = primaryChapter.id,
            companionChapterId = companionChapter.id,
        )

        return ResolvedCompanionChapter(
            companionManga = companionManga,
            companionChapter = companionChapter,
            pageOffset = savedOffset ?: 0,
            isAutoPaired = isAutoPaired,
            hasSavedOffset = savedOffset != null,
        )
    }

    companion object {
        private const val CHAPTER_NUMBER_EPSILON = 1e-4
    }
}
