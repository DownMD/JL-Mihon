package eu.kanade.tachiyomi.ui.reader.model

import androidx.compose.runtime.Immutable
import mihon.domain.dictionary.model.DictionaryTermCard

@Immutable
data class ChapterLookupEntry(
    val key: String,
    val chapterId: Long,
    val expression: String,
    val reading: String,
    val surfaceForm: String,
    val primaryGloss: String,
    val sentence: String,
    val croppedPanelUri: String = "",
    val termCard: DictionaryTermCard,
    val alreadyInAnki: Boolean = false,
)
