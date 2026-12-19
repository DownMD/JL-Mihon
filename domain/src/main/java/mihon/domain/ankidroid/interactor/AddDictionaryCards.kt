package mihon.domain.ankidroid.interactor

import mihon.domain.ankidroid.repository.AnkiDroidRepository
import mihon.domain.dictionary.model.DictionaryTermCard

class AddDictionaryCards(
    private val repository: AnkiDroidRepository,
) {
    suspend operator fun invoke(cards: List<DictionaryTermCard>): AnkiDroidRepository.BatchResult {
        return repository.addCards(cards)
    }
}
