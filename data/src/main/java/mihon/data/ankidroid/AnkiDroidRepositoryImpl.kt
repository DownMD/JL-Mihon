package mihon.data.ankidroid

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.util.isNotEmpty
import com.ichi2.anki.FlashCardsContract
import com.ichi2.anki.api.AddContentApi
import com.ichi2.anki.api.AddContentApi.Companion.READ_WRITE_PERMISSION
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.domain.ankidroid.repository.AnkiDroidRepository
import mihon.domain.dictionary.model.DictionaryTermCard
import mihon.domain.knownword.service.AnkiFieldSanitizer
import mihon.domain.ocr.service.FuriganaFormatter
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.ankidroid.service.AnkiDroidPreferences
import java.util.concurrent.atomic.AtomicInteger

private val TAG_DELIMITERS = "[,\\s]+".toRegex()
private val DISALLOWED_TAG_CHARS = "[\"\\u0000-\\u001F\\u007F]".toRegex()
private val SOURCE_TAG_SEPARATORS = "[\\s\\p{Z},:]+".toRegex()

internal fun buildAnkiMediaFilename(
    prefix: String,
    timestampMs: Long,
    sequence: Int,
    extension: String,
): String {
    return "$prefix-$timestampMs-$sequence.$extension"
}

internal suspend fun executeAnkiBatchExport(
    cards: List<DictionaryTermCard>,
    isAvailable: () -> Boolean,
    findExistingExpressions: suspend (List<String>) -> Set<String>,
    addSingleNote: suspend (DictionaryTermCard) -> Boolean,
): AnkiDroidRepository.BatchResult {
    if (cards.isEmpty()) return AnkiDroidRepository.BatchResult()
    if (!isAvailable()) return AnkiDroidRepository.BatchResult(notAvailable = true)

    val existing = runCatching {
        findExistingExpressions(cards.map { it.expression })
    }.getOrDefault(emptySet())

    val seenExpressions = existing.toMutableSet()
    var addedCount = 0
    var duplicateCount = 0
    var failedCount = 0

    for (card in cards) {
        if (!seenExpressions.add(card.expression)) {
            duplicateCount++
            continue
        }
        val added = runCatching { addSingleNote(card) }.getOrDefault(false)
        if (added) {
            addedCount++
        } else {
            failedCount++
        }
    }

    return AnkiDroidRepository.BatchResult(
        addedCount = addedCount,
        duplicateCount = duplicateCount,
        failedCount = failedCount,
    )
}

internal fun sanitizeAnkiTag(rawTag: String): String {
    return rawTag
        .replace(DISALLOWED_TAG_CHARS, "")
        .trim(':', ' ')
}

internal fun addAdditionalAnkiTag(tags: Set<String>, additionalTag: String): Set<String> {
    if (additionalTag.isBlank()) return tags
    val newTags = additionalTag
        .split(TAG_DELIMITERS)
        .map { sanitizeAnkiTag(it) }
        .filter { it.isNotBlank() }
    return tags + newTags
}

internal fun buildAnkiTags(card: DictionaryTermCard, additionalTag: String, includeMangaSource: Boolean): Set<String> {
    val tags = addAdditionalAnkiTag(card.tags, additionalTag)
    val source = card.mangaSource ?: return tags
    if (!includeMangaSource) return tags

    val title = source.title.toSourceTagSegment()
    if (title.isEmpty()) return tags

    val mangaTag = "yomihon::$title"
    val chapter = source.chapter.orEmpty().toSourceTagSegment()
    return buildSet {
        addAll(tags)
        add(mangaTag)
        if (chapter.isNotEmpty()) add("$mangaTag::$chapter")
    }
}

private fun String.toSourceTagSegment(): String =
    sanitizeAnkiTag(replace(SOURCE_TAG_SEPARATORS, "_")).trim('_')

class AnkiDroidRepositoryImpl(
    context: Context,
    private val ankiDroidPreferences: AnkiDroidPreferences,
) : AnkiDroidRepository {

    private val appContext = context.applicationContext
    private val api by lazy { AddContentApi(appContext) }

    // Cache IDs to prevent repetitive DB queries
    private var cachedDeckId: Long? = null
    private var cachedModelId: Long? = null
    private val mediaSeq = AtomicInteger(0)

    private data class ExportTarget(
        val deckId: Long,
        val modelId: Long,
        val modelFields: List<String>,
        val fieldMappings: Map<String, String>,
        val additionalTag: String,
    )

    private fun isAnkiInstalledWithPermission(): Boolean {
        return AddContentApi.getAnkiDroidPackageName(appContext) != null &&
            ContextCompat.checkSelfPermission(appContext, READ_WRITE_PERMISSION) == PackageManager.PERMISSION_GRANTED
    }

    private suspend fun resolveExportTarget(): ExportTarget? {
        val preferredDeckId = ankiDroidPreferences.deckId().get()
        val preferredDeckName = ankiDroidPreferences.deckName().get()
        val preferredModelId = ankiDroidPreferences.modelId().get()
        val preferredModelName = ankiDroidPreferences.modelName().get()

        val deckId = getOrCreateDeck(name = preferredDeckName, id = preferredDeckId) ?: return null
        val modelId = getOrCreateModel(name = preferredModelName, deckId = deckId, id = preferredModelId) ?: return null
        val modelFields = api.getFieldList(modelId)?.toList() ?: emptyList()
        if (modelFields.isEmpty()) return null

        return ExportTarget(
            deckId = deckId,
            modelId = modelId,
            modelFields = modelFields,
            fieldMappings = ankiDroidPreferences.fieldMappings().get(),
            additionalTag = ankiDroidPreferences.additionalTag().get(),
        )
    }

    override suspend fun addCard(card: DictionaryTermCard): AnkiDroidRepository.Result = withContext(Dispatchers.IO) {
        // Check for AnkiDroid installation and card permissions, since they're needed for the API
        if (!isAnkiInstalledWithPermission()) {
            return@withContext AnkiDroidRepository.Result.NotAvailable
        }

        try {
            val target = resolveExportTarget()
                ?: return@withContext AnkiDroidRepository.Result.Error()

            val pictureFilename = importPicture(card.pictureUrl)
            val audioFilename = importAudio(card.audio)

            val fieldValues =
                buildFieldValues(card, target.modelFields, target.fieldMappings, pictureFilename, audioFilename)

            val tags = buildAnkiTags(
                card = card,
                additionalTag = target.additionalTag,
                includeMangaSource = ankiDroidPreferences.mangaSourceTags().get(),
            )
            val added = api.addNote(target.modelId, target.deckId, fieldValues, tags)

            if (added != null && added > 0) AnkiDroidRepository.Result.Added else AnkiDroidRepository.Result.Error()
        } catch (e: Exception) {
            AnkiDroidRepository.Result.Error(e)
        }
    }

    override suspend fun addCards(cards: List<DictionaryTermCard>): AnkiDroidRepository.BatchResult =
        withContext(Dispatchers.IO) {
            if (cards.isEmpty()) return@withContext AnkiDroidRepository.BatchResult()
            if (!isAnkiInstalledWithPermission()) {
                return@withContext AnkiDroidRepository.BatchResult(notAvailable = true)
            }

            val target = runCatching { resolveExportTarget() }.getOrNull()
                ?: return@withContext AnkiDroidRepository.BatchResult(failedCount = cards.size)

            executeAnkiBatchExport(
                cards = cards,
                isAvailable = { true },
                findExistingExpressions = { expressions ->
                    val duplicates = api.findDuplicateNotes(target.modelId, expressions)
                        ?: return@executeAnkiBatchExport emptySet()
                    buildSet {
                        for (i in expressions.indices) {
                            val notes = duplicates[i]
                            if (notes != null && notes.isNotEmpty()) {
                                add(expressions[i])
                            }
                        }
                    }
                },
                addSingleNote = { card ->
                    val pictureFilename = importPicture(card.pictureUrl)
                    val audioFilename = importAudio(card.audio)
                    val fieldValues = buildFieldValues(
                        card = card,
                        modelFields = target.modelFields,
                        fieldMappings = target.fieldMappings,
                        pictureFilename = pictureFilename,
                        audioFilename = audioFilename,
                    )
                    val tags = buildAnkiTags(
                        card = card,
                        additionalTag = target.additionalTag,
                        includeMangaSource = ankiDroidPreferences.mangaSourceTags().get(),
                    )
                    val added = api.addNote(target.modelId, target.deckId, fieldValues, tags)
                    added != null && added > 0
                },
            )
        }

    override suspend fun findExistingNotes(expressions: List<String>): Set<String> = withContext(Dispatchers.IO) {
        if (expressions.isEmpty()) return@withContext emptySet()

        if (!isAnkiInstalledWithPermission()) {
            return@withContext emptySet()
        }

        try {
            val target = resolveExportTarget() ?: return@withContext emptySet()
            val duplicates = api.findDuplicateNotes(target.modelId, expressions)
                ?: return@withContext emptySet()

            buildSet {
                for (i in expressions.indices) {
                    val notes = duplicates[i]
                    if (notes != null && notes.isNotEmpty()) {
                        add(expressions[i])
                    }
                }
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Failed to check existing AnkiDroid expressions" }
            emptySet()
        }
    }

    override suspend fun getNoteFieldValues(
        deckName: String,
        fieldIndex: Int,
    ): AnkiDroidRepository.NoteFieldValuesResult = withContext(Dispatchers.IO) {
        if (deckName.isBlank()) {
            return@withContext AnkiDroidRepository.NoteFieldValuesResult.Error(
                IllegalArgumentException("Deck name is blank"),
            )
        }
        if (fieldIndex < 0) {
            return@withContext AnkiDroidRepository.NoteFieldValuesResult.Error(
                IllegalArgumentException("Field index must be >= 0"),
            )
        }
        if (!isAnkiInstalledWithPermission()) {
            return@withContext AnkiDroidRepository.NoteFieldValuesResult.Unavailable
        }

        val escapedDeck = deckName.replace("\\", "\\\\").replace("\"", "\\\"")
        val selection = "deck:\"$escapedDeck\""

        try {
            val values = LinkedHashSet<String>()
            appContext.contentResolver.query(
                FlashCardsContract.Note.CONTENT_URI,
                arrayOf(FlashCardsContract.Note.FLDS),
                selection,
                null,
                null,
            )?.use { cursor ->
                val fldsIndex = cursor.getColumnIndex(FlashCardsContract.Note.FLDS)
                if (fldsIndex < 0) {
                    return@withContext AnkiDroidRepository.NoteFieldValuesResult.Error(
                        IllegalStateException("FLDS column missing from AnkiDroid Note cursor"),
                    )
                }
                while (cursor.moveToNext()) {
                    val rawFields = cursor.getString(fldsIndex) ?: continue
                    val sanitized = AnkiFieldSanitizer.extractAndSanitize(rawFields, fieldIndex) ?: continue
                    values.add(sanitized)
                }
            } ?: return@withContext AnkiDroidRepository.NoteFieldValuesResult.Unavailable

            AnkiDroidRepository.NoteFieldValuesResult.Success(values.toList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            AnkiDroidRepository.NoteFieldValuesResult.Unavailable
        } catch (e: android.os.RemoteException) {
            AnkiDroidRepository.NoteFieldValuesResult.Error(e)
        } catch (e: Exception) {
            AnkiDroidRepository.NoteFieldValuesResult.Error(e)
        }
    }

    /**
     * Build an array of field values based on model fields and field mappings.
     */
    private fun buildFieldValues(
        card: DictionaryTermCard,
        modelFields: List<String>,
        fieldMappings: Map<String, String>,
        pictureFilename: String?,
        audioFilename: String?,
    ): Array<String> {
        return modelFields.map { noteField ->
            val appField = fieldMappings[noteField]
            if (appField == "picture") {
                if (pictureFilename != null) {
                    "<img src=\"$pictureFilename\" style=\"margin-top: 16px;\">"
                } else {
                    ""
                }
            } else if (appField == "audio") {
                audioFilename?.let { "[sound:$it]" }.orEmpty()
            } else if (appField == "furigana") {
                formatFurigana(card.expression, card.reading)
            } else if (appField == "sentence") {
                val sentence = card.sentence
                if (ankiDroidPreferences.boldSentenceWord().get()) {
                    formatSentenceWithBoldWord(
                        sentence = sentence,
                        expression = card.expression,
                        reading = card.reading,
                        surface = card.sentenceSurface,
                    )
                } else {
                    sentence
                }
            } else if (appField != null) {
                card.getFieldValue(appField)
            } else {
                ""
            }
        }.toTypedArray()
    }

    private fun importPicture(pictureUrl: String): String? {
        if (pictureUrl.isBlank()) return null
        return runCatching {
            val uri = pictureUrl.toUri()
            val mimeType = appContext.contentResolver.getType(uri)
            val extension = ImageUtil.getExtensionFromMimeType(mimeType) {
                appContext.contentResolver.openInputStream(uri)!!
            }
            importMedia(
                uri = uri.toString(),
                preferredName = buildAnkiMediaFilename(
                    prefix = "yomihon",
                    timestampMs = System.currentTimeMillis(),
                    sequence = mediaSeq.incrementAndGet(),
                    extension = extension,
                ),
            )
        }.getOrNull()
    }

    private fun importAudio(audioPath: String): String? {
        if (audioPath.isBlank()) return null
        return runCatching {
            val file = java.io.File(audioPath)
            if (!file.isFile) return@runCatching null
            val extension = file.extension.ifBlank { "mp3" }
            val uri = file.getUriCompat()
            importMedia(
                uri = uri.toString(),
                preferredName = buildAnkiMediaFilename(
                    prefix = "yomihon-audio",
                    timestampMs = System.currentTimeMillis(),
                    sequence = mediaSeq.incrementAndGet(),
                    extension = extension,
                ),
            )
        }.getOrNull()
    }

    private fun importMedia(
        uri: String,
        preferredName: String,
    ): String? {
        AddContentApi.getAnkiDroidPackageName(appContext)?.let { packageName ->
            appContext.grantUriPermission(
                packageName,
                uri.toUri(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }

        val contentValues = ContentValues()
        contentValues.put(FlashCardsContract.AnkiMedia.FILE_URI, uri)
        contentValues.put(FlashCardsContract.AnkiMedia.PREFERRED_NAME, preferredName)

        val returnUri = appContext.contentResolver.insert(
            FlashCardsContract.AnkiMedia.CONTENT_URI,
            contentValues,
        ) ?: return null

        return returnUri.lastPathSegment ?: preferredName
    }

    private fun java.io.File.getUriCompat(): Uri {
        return FileProvider.getUriForFile(
            appContext,
            appContext.packageName + ".provider",
            this,
        )
    }

    override suspend fun getDecks(): Map<Long, String> = withContext(Dispatchers.IO) {
        api.deckList ?: emptyMap()
    }

    override suspend fun getModels(minFields: Int): Map<Long, String> = withContext(Dispatchers.IO) {
        api.getModelList(minFields) ?: emptyMap()
    }

    override suspend fun getModelFields(modelId: Long): List<String> = withContext(Dispatchers.IO) {
        api.getFieldList(modelId)?.toList() ?: emptyList()
    }

    override suspend fun isApiAvailable(): Boolean = withContext(Dispatchers.IO) {
        AddContentApi.getAnkiDroidPackageName(appContext) != null
    }

    override suspend fun hasPermission(): Boolean = withContext(Dispatchers.IO) {
        ContextCompat.checkSelfPermission(appContext, READ_WRITE_PERMISSION) == PackageManager.PERMISSION_GRANTED
    }

    override suspend fun getOrCreateDeck(name: String, id: Long): Long? = withContext(Dispatchers.IO) {
        try {
            if (id > 0) {
                val decks = api.deckList ?: emptyMap()
                if (decks.containsKey(id)) {
                    cachedDeckId = id
                    return@withContext id
                }
            }

            val decks = api.deckList ?: emptyMap()
            val existingDeck = decks.entries.firstOrNull { it.value == name }
            if (existingDeck != null) {
                cachedDeckId = existingDeck.key
                return@withContext existingDeck.key
            }

            val newDeckId = api.addNewDeck(name)
            if (newDeckId != null && newDeckId > 0) {
                cachedDeckId = newDeckId
                newDeckId
            } else {
                null
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Failed to get or create AnkiDroid deck '$name'" }
            null
        }
    }

    override suspend fun getOrCreateModel(name: String, deckId: Long, id: Long): Long? = withContext(Dispatchers.IO) {
        try {
            if (id > 0) {
                val models = api.modelList ?: emptyMap()
                if (models.containsKey(id)) {
                    cachedModelId = id
                    return@withContext id
                }
            }

            val models = api.modelList ?: emptyMap()
            val existingModel = models.entries.firstOrNull { it.value == name }
            if (existingModel != null) {
                cachedModelId = existingModel.key
                return@withContext existingModel.key
            }

            val newModelId = api.addNewCustomModel(
                name,
                YOMIHON_FIELDS,
                YOMIHON_CARD_NAMES,
                YOMIHON_FRONT,
                YOMIHON_BACK,
                YOMIHON_CSS,
                deckId,
                null,
            )
            if (newModelId != null && newModelId > 0) {
                cachedModelId = newModelId
                newModelId
            } else {
                null
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Failed to get or create AnkiDroid model '$name'" }
            null
        }
    }

    companion object {
        // Yomihon Card default model definition
        private val YOMIHON_FIELDS = arrayOf(
            "Word",
            "Word Reading",
            "Word Meaning",
            "Sentence",
            "Word Audio",
            "Pitch Accent",
            "Frequency",
            "Picture",
            "Notes",
        )

        private val YOMIHON_CARD_NAMES = arrayOf("Yomihon Card")

        private val YOMIHON_FRONT = arrayOf(
            """
            <div lang="ja">
            {{Word}}
            </div>
            """.trimIndent(),
        )

        private val YOMIHON_BACK = arrayOf(
            """
            <div lang="ja" class="main-wrapper">

            <div class="word-reading" style='font-size: 32px'>{{Word Reading}}</div>

            <hr>

            <div class="glossary">{{Word Meaning}}</div>

            <hr>

            <div style='font-size: 18px;'>{{Sentence}}</div>
            <div style='font-size: 20px; padding-bottom:10px'></div>

            <div style='font-size: 20px;'>
            {{Word Audio}}

            </div>

            <!-- Flexbox for centering-->
            {{#Pitch Accent}}
            	<br><div style='font-size: 12px; display: flex; justify-content: center; margin-top: -40px;'>{{Pitch Accent}}</div>
            {{/Pitch Accent}}

            <br><div style='font-size: 12px; text-align: left; margin-top: -40px;'>{{Frequency}}
            </div>

            <div style="margin-top: 30px;">
            {{Picture}}
            </div>

            {{#Notes}}
            	<br>
            	<div style='font-size: 20px; padding-top:12px; border: solid gray 1px; color: #D5D6DB;'>{{Notes}}</div>
            {{/Notes}}

            </div>
            """.trimIndent(),
        )

        private const val YOMIHON_CSS = """
.card {
 font-family: "ヒラギノ角ゴ Pro W3", "Hiragino Kaku Gothic Pro", "Noto Sans JP", "Noto Sans CJK JP", Osaka, "メイリオ", Meiryo, "ＭＳ Ｐゴシック", "MS PGothic", "MS UI Gothic", sans-serif;
 font-size: 44px;
 text-align: center;
}

img {
	max-width: 900px;
	max-height: 900px;
}

.mobile img {
	max-width: 90vw;
}

b{color: #5586cd}

.glossary {
  font-size: 16px;
  padding-bottom: 20px;
  text-align: left;
}

.glossary table {
  border-collapse: collapse;
  border-spacing: 0;
}

.glossary th,
.glossary td {
  border: 1px solid #8a8a8a;
  padding: 0.25em 0.5em;
  vertical-align: top;
}

.glossary th {
  font-weight: bold;
}

.word-reading rt {
	font-size: 45%;
}

.mobile .main-wrapper {
  width: 100%;
  margin: 0 auto;
}
.main-wrapper {
  width: 50%;
  margin: 0 auto;
}

[data-sc-content|="attribution"] {
  display: none;
}

.mobile span[data-sc-class="tag"] {
  border-radius: 0.3em;
  font-size: 0.8em;
  font-weight: bold;
  margin-right: 0.5em;
  padding: 0.2em 0.3em;
  vertical-align: text-bottom;
  word-break: keep-all;
}
.mobile span[data-sc-content="part-of-speech-info"] {
  background-color: rgb(86, 86, 86);
  color: white;
}
"""
    }
}

internal fun formatSentenceWithBoldWord(
    sentence: String,
    expression: String,
    reading: String = "",
    surface: String = "",
): String {
    if (sentence.isBlank()) return sentence

    boldTarget(sentence, surface)?.let { return it }
    boldTarget(sentence, expression)?.let { return it }
    boldTarget(sentence, reading)?.let { return it }

    return sentence
}

// basic check, good enough, but not entirely accurate
private fun containsNonLatin(text: String): Boolean {
    return text.any { char -> char.code > 0x7F && !Character.isWhitespace(char) }
}

private fun boldTarget(sentence: String, target: String): String? {
    if (target.isBlank()) return null

    val patternStr = if (containsNonLatin(target)) {
        target.map { Regex.escape(it.toString()) }.joinToString("\\s*")
    } else {
        Regex.escape(target)
    }

    val regex = Regex(patternStr, RegexOption.IGNORE_CASE)
    if (!regex.containsMatchIn(sentence)) return null

    val alreadyBoldedRegex = Regex("<b>\\s*(?:$patternStr)\\s*</b>", RegexOption.IGNORE_CASE)
    if (alreadyBoldedRegex.containsMatchIn(sentence)) {
        return sentence
    }

    return regex.replace(sentence) { "<b>${it.value}</b>" }
}

internal fun formatFurigana(expression: String, reading: String): String {
    return FuriganaFormatter.formatFurigana(expression, reading)
}
