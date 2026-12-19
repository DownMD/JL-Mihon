package mihon.data.immersion

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import mihon.domain.immersion.model.DailyImmersionStats
import mihon.domain.immersion.repository.ImmersionStatsRepository
import tachiyomi.data.Database

class ImmersionStatsRepositoryImpl(
    private val database: Database,
) : ImmersionStatsRepository {

    override suspend fun incrementPage(
        dateEpochDay: Long,
        charactersRead: Long,
        readingTimeMs: Long,
    ) {
        database.immersion_statsQueries.upsertIncrementPage(
            dateEpochDay = dateEpochDay,
            charactersRead = charactersRead,
            readingTimeMs = readingTimeMs,
        )
    }

    override suspend fun incrementLookups(
        dateEpochDay: Long,
        delta: Long,
    ) {
        database.immersion_statsQueries.upsertIncrementLookups(
            dateEpochDay = dateEpochDay,
            delta = delta,
        )
    }

    override suspend fun getStatsInRange(
        startEpochDay: Long,
        endEpochDay: Long,
    ): List<DailyImmersionStats> {
        return database.immersion_statsQueries
            .getStatsInRange(startEpochDay, endEpochDay)
            .awaitAsList()
            .map { row ->
                DailyImmersionStats(
                    dateEpochDay = row.date_epoch_day,
                    charactersRead = row.characters_read,
                    pagesRead = row.pages_read,
                    lookupsCount = row.lookups_count,
                    readingTimeMs = row.reading_time_ms,
                )
            }
    }

    override suspend fun getActiveDaysDescending(maxEpochDay: Long): List<Long> {
        return database.immersion_statsQueries
            .getActiveDaysDescending(maxEpochDay)
            .awaitAsList()
    }

    override suspend fun getTotalLookups(): Long {
        return database.immersion_statsQueries
            .getTotalLookups()
            .awaitAsOne()
    }
}
