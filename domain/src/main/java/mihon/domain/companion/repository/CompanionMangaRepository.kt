package mihon.domain.companion.repository

import kotlinx.coroutines.flow.Flow

interface CompanionMangaRepository {
    suspend fun getCompanionMangaId(primaryMangaId: Long): Long?
    fun subscribeCompanionMangaId(primaryMangaId: Long): Flow<Long?>
    suspend fun setCompanionManga(primaryMangaId: Long, companionMangaId: Long)
    suspend fun removeCompanionManga(primaryMangaId: Long)
    suspend fun getPageOffset(primaryChapterId: Long, companionChapterId: Long): Int
    suspend fun getPageOffsetOrNull(primaryChapterId: Long, companionChapterId: Long): Int?
    suspend fun setPageOffset(primaryChapterId: Long, companionChapterId: Long, pageOffset: Int)
}
