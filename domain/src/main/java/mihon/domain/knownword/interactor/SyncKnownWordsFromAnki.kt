package mihon.domain.knownword.interactor

import mihon.domain.ankidroid.repository.AnkiDroidRepository
import mihon.domain.knownword.model.KnownWordSource
import mihon.domain.knownword.model.KnownWordSyncResult
import mihon.domain.knownword.repository.KnownWordRepository

class SyncKnownWordsFromAnki(
    private val ankiDroidRepository: AnkiDroidRepository,
    private val knownWordRepository: KnownWordRepository,
) {
    suspend operator fun invoke(
        deckName: String,
        fieldIndex: Int,
    ): KnownWordSyncResult {
        if (deckName.isBlank()) {
            return KnownWordSyncResult(error = IllegalArgumentException("Deck name is blank"))
        }

        return when (val result = ankiDroidRepository.getNoteFieldValues(deckName, fieldIndex)) {
            is AnkiDroidRepository.NoteFieldValuesResult.Success -> {
                val words = result.values
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                knownWordRepository.replaceSourceWords(KnownWordSource.ANKIDROID, words)
                KnownWordSyncResult(syncedCount = words.size)
            }
            AnkiDroidRepository.NoteFieldValuesResult.Unavailable -> {
                KnownWordSyncResult(unavailable = true)
            }
            is AnkiDroidRepository.NoteFieldValuesResult.Error -> {
                KnownWordSyncResult(error = result.throwable)
            }
        }
    }
}
