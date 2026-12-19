package mihon.domain.immersion.repository

import mihon.domain.immersion.model.DailyImmersionStats

interface ImmersionStatsRepository {
    suspend fun incrementPage(
        dateEpochDay: Long,
        charactersRead: Long,
        readingTimeMs: Long,
    )

    suspend fun incrementLookups(
        dateEpochDay: Long,
        delta: Long = 1L,
    )

    suspend fun getStatsInRange(
        startEpochDay: Long,
        endEpochDay: Long,
    ): List<DailyImmersionStats>

    suspend fun getActiveDaysDescending(maxEpochDay: Long): List<Long>

    suspend fun getTotalLookups(): Long
}
