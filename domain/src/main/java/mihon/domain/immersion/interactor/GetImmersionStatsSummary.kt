package mihon.domain.immersion.interactor

import mihon.domain.immersion.model.ImmersionStatsSummary
import mihon.domain.immersion.repository.ImmersionStatsRepository
import java.time.LocalDate

class GetImmersionStatsSummary(
    private val immersionStatsRepository: ImmersionStatsRepository,
    private val todayEpochDay: () -> Long = { LocalDate.now().toEpochDay() },
) {
    suspend fun await(): ImmersionStatsSummary {
        val today = todayEpochDay()
        val weekStart = today - 6L
        val statsInWeek = immersionStatsRepository.getStatsInRange(weekStart, today)
        val todayRow = statsInWeek.firstOrNull { it.dateEpochDay == today }
        val activeDays = immersionStatsRepository.getActiveDaysDescending(today)
        val totalLookups = immersionStatsRepository.getTotalLookups()

        return ImmersionStatsSummary(
            todayCharacters = todayRow?.charactersRead ?: 0L,
            todayPages = todayRow?.pagesRead ?: 0L,
            todayLookups = todayRow?.lookupsCount ?: 0L,
            last7DaysCharacters = statsInWeek.sumOf { it.charactersRead },
            streakDays = calculateStreakDays(activeDays, today),
            totalLookups = totalLookups,
        )
    }

    internal fun calculateStreakDays(activeDaysDescending: List<Long>, today: Long): Int {
        if (activeDaysDescending.isEmpty()) return 0
        val activeSet = activeDaysDescending.toHashSet()
        var cursor = when {
            today in activeSet -> today
            (today - 1L) in activeSet -> today - 1L
            else -> return 0
        }
        var streak = 0
        while (cursor in activeSet) {
            streak++
            cursor--
        }
        return streak
    }
}
