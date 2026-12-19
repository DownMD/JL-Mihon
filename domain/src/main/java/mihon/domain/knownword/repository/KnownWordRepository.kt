package mihon.domain.knownword.repository

import mihon.domain.knownword.model.KnownWordSource

interface KnownWordRepository {
    suspend fun getKnownWordSet(): Set<String>
    suspend fun replaceSourceWords(source: KnownWordSource, words: Collection<String>)
    suspend fun countKnownWords(): Long
}
