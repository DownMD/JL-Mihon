package mihon.domain.companion.model

import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

data class ResolvedCompanionChapter(
    val companionManga: Manga,
    val companionChapter: Chapter,
    val pageOffset: Int,
    val isAutoPaired: Boolean,
    val hasSavedOffset: Boolean = false,
)

enum class BilingualPeekMode {
    HOLD_TO_PEEK,
    TAP_TO_TOGGLE,
}
