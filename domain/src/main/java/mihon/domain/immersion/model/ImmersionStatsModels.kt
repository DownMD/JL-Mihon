package mihon.domain.immersion.model

data class DailyImmersionStats(
    val dateEpochDay: Long,
    val charactersRead: Long,
    val pagesRead: Long,
    val lookupsCount: Long,
    val readingTimeMs: Long,
)

data class ImmersionStatsSummary(
    val todayCharacters: Long,
    val todayPages: Long,
    val todayLookups: Long,
    val last7DaysCharacters: Long,
    val streakDays: Int,
    val totalLookups: Long,
)
