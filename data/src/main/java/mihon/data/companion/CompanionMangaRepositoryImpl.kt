package mihon.data.companion

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import kotlinx.coroutines.flow.Flow
import mihon.domain.companion.repository.CompanionMangaRepository
import tachiyomi.data.Database
import tachiyomi.data.subscribeToOneOrNull

class CompanionMangaRepositoryImpl(
    private val database: Database,
) : CompanionMangaRepository {

    override suspend fun getCompanionMangaId(primaryMangaId: Long): Long? {
        return database.companion_mangaQueries
            .getCompanionByPrimaryId(primaryMangaId)
            .awaitAsOneOrNull()
    }

    override fun subscribeCompanionMangaId(primaryMangaId: Long): Flow<Long?> {
        return database.companion_mangaQueries
            .getCompanionByPrimaryId(primaryMangaId)
            .subscribeToOneOrNull()
    }

    override suspend fun setCompanionManga(primaryMangaId: Long, companionMangaId: Long) {
        database.companion_mangaQueries.upsertCompanion(
            primaryMangaId = primaryMangaId,
            companionMangaId = companionMangaId,
            createdAt = System.currentTimeMillis(),
        )
    }

    override suspend fun removeCompanionManga(primaryMangaId: Long) {
        database.companion_mangaQueries.deleteCompanion(primaryMangaId)
    }

    override suspend fun getPageOffset(primaryChapterId: Long, companionChapterId: Long): Int {
        return getPageOffsetOrNull(primaryChapterId, companionChapterId) ?: 0
    }

    override suspend fun getPageOffsetOrNull(primaryChapterId: Long, companionChapterId: Long): Int? {
        return database.companion_mangaQueries
            .getPageOffset(primaryChapterId, companionChapterId)
            .awaitAsOneOrNull()
            ?.toInt()
    }

    override suspend fun setPageOffset(primaryChapterId: Long, companionChapterId: Long, pageOffset: Int) {
        database.companion_mangaQueries.upsertPageOffset(
            primaryChapterId = primaryChapterId,
            companionChapterId = companionChapterId,
            pageOffset = pageOffset.toLong(),
        )
    }
}
