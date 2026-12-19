package mihon.domain.knownword.model

enum class KnownWordStatus(val code: Long) {
    KNOWN(1L),
}

enum class KnownWordSource(val code: Long) {
    ANKIDROID(0L),
}

data class KnownWordSyncResult(
    val syncedCount: Int = 0,
    val unavailable: Boolean = false,
    val error: Throwable? = null,
)
