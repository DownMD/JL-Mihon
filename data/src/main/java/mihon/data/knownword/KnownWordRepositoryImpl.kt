package mihon.data.knownword

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import mihon.domain.knownword.model.KnownWordSource
import mihon.domain.knownword.model.KnownWordStatus
import mihon.domain.knownword.repository.KnownWordRepository
import tachiyomi.data.Database

class KnownWordRepositoryImpl(
    private val database: Database,
) : KnownWordRepository {

    @Volatile
    private var cachedWords: Set<String>? = null

    override suspend fun getKnownWordSet(): Set<String> {
        cachedWords?.let { return it }
        return database.known_wordsQueries
            .getAllKnownWords()
            .awaitAsList()
            .toHashSet()
            .also { cachedWords = it }
    }

    override suspend fun replaceSourceWords(source: KnownWordSource, words: Collection<String>) {
        val now = System.currentTimeMillis()
        val distinct = words.asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()

        database.transaction {
            database.known_wordsQueries.deleteBySource(source.code)
            for (word in distinct) {
                database.known_wordsQueries.upsertWord(
                    word = word,
                    status = KnownWordStatus.KNOWN.code,
                    source = source.code,
                    updatedAt = now,
                )
            }
        }

        // Refresh the single in-memory snapshot after commit
        cachedWords = database.known_wordsQueries
            .getAllKnownWords()
            .awaitAsList()
            .toHashSet()
    }

    override suspend fun countKnownWords(): Long {
        return database.known_wordsQueries
            .countKnownWords()
            .awaitAsOne()
    }
}
