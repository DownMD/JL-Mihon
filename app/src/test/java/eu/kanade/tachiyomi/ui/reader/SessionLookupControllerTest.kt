package eu.kanade.tachiyomi.ui.reader

import eu.kanade.tachiyomi.ui.dictionary.DictionarySearchScreenModel
import eu.kanade.tachiyomi.ui.reader.model.ChapterLookupEntry
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import mihon.domain.companion.service.JapaneseLearningPreferences
import mihon.domain.dictionary.model.Dictionary
import mihon.domain.dictionary.model.DictionaryTerm
import mihon.domain.dictionary.model.DictionaryTermCard
import mihon.domain.dictionary.model.GlossaryEntry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference

@OptIn(ExperimentalCoroutinesApi::class)
class SessionLookupControllerTest {

    private lateinit var preferences: JapaneseLearningPreferences
    private lateinit var recapEnabledPref: Preference<Boolean>

    @BeforeEach
    fun setUp() {
        recapEnabledPref = mockk { every { get() } returns true }
        preferences = mockk { every { chapterRecapEnabled() } returns recapEnabledPref }
    }

    private fun sampleEntry(
        chapterId: Long,
        expression: String,
        reading: String,
    ): ChapterLookupEntry {
        return ChapterLookupEntry(
            key = SessionLookupController.lookupKey(expression, reading),
            chapterId = chapterId,
            expression = expression,
            reading = reading,
            surfaceForm = expression,
            primaryGloss = "gloss for $expression",
            sentence = "Sentence with $expression",
            termCard = DictionaryTermCard(expression = expression, reading = reading),
        )
    }

    private fun TestScope.createController(
        cropProvider: suspend (Long, String) -> String? = { _, key -> "content://crop/$key" },
    ): SessionLookupController {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return SessionLookupController(
            context = null,
            japaneseLearningPreferences = preferences,
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            cropPanelToUri = { chapterId, key, _, _, _ -> cropProvider(chapterId, key) },
        )
    }

    @Test
    fun `deduplicates lookups, excludes mid-chapter manual exports, and prevents duplicate recap`() = runTest {
        val controller = createController()
        try {
            controller.onActiveChapterChanged(100L)
            controller.recordLookup(100L, sampleEntry(100L, "食べる", "たべる"), null, null) { null }
            controller.recordLookup(100L, sampleEntry(100L, "食べる", "たべる"), null, null) { null }
            controller.recordLookup(100L, sampleEntry(100L, "飲む", "のむ"), null, null) { null }
            advanceUntilIdle()

            controller.markManuallyExported("飲む", "のむ")
            advanceUntilIdle()

            val snapshot = controller.consumeSnapshotIfEligible(100L)
            assertNotNull(snapshot)
            assertEquals(1, snapshot!!.size)
            assertEquals("食べる", snapshot.first().expression)
            assertEquals("content://crop/食べる|たべる", snapshot.first().croppedPanelUri)
            assertEquals("content://crop/食べる|たべる", snapshot.first().termCard.pictureUrl)

            // Second attempt for the same chapter returns null (shownRecapChapterIds guard)
            controller.recordLookup(100L, sampleEntry(100L, "走る", "はしる"), null, null) { null }
            advanceUntilIdle()
            assertNull(controller.consumeSnapshotIfEligible(100L))
        } finally {
            controller.cleanup()
        }
    }

    @Test
    fun `skips recording when chapterRecapEnabled is false`() = runTest {
        every { recapEnabledPref.get() } returns false
        val controller = createController()
        try {
            controller.onActiveChapterChanged(200L)
            controller.recordLookup(200L, sampleEntry(200L, "本", "ほん"), null, null) { null }
            advanceUntilIdle()

            assertNull(controller.consumeSnapshotIfEligible(200L))
        } finally {
            controller.cleanup()
        }
    }

    @Test
    fun `resets silently on active chapter change`() = runTest {
        val controller = createController()
        try {
            controller.onActiveChapterChanged(300L)
            controller.recordLookup(300L, sampleEntry(300L, "猫", "ねこ"), null, null) { null }
            advanceUntilIdle()

            controller.onActiveChapterChanged(301L)
            advanceUntilIdle()

            assertNull(controller.consumeSnapshotIfEligible(300L))
            assertNull(controller.consumeSnapshotIfEligible(301L))
        } finally {
            controller.cleanup()
        }
    }

    @Test
    fun `awaits in-flight crop within bounded timeout when snapshotting`() = runTest {
        val gate = CompletableDeferred<String>()
        val controller = createController(cropProvider = { _, _ -> gate.await() })
        try {
            controller.onActiveChapterChanged(400L)
            controller.recordLookup(400L, sampleEntry(400L, "山", "やま"), null, null) { null }
            advanceUntilIdle()

            // Timeout expires before gate completes -> snapshot still succeeds with empty URI
            val snapshot = controller.consumeSnapshotIfEligible(400L, cropWaitTimeoutMs = 50L)
            assertNotNull(snapshot)
            assertEquals(1, snapshot!!.size)
            assertEquals("", snapshot.first().croppedPanelUri)
        } finally {
            controller.cleanup()
        }
    }

    @Test
    fun `extractPrimaryGloss and buildGroupedTermCard format definitions cleanly`() {
        val dict = Dictionary(
            id = 1L,
            title = "JMdict",
            revision = "1",
            version = 3,
            priority = 1,
            isEnabled = true,
        )
        val term = DictionaryTerm(
            id = 1L,
            dictionaryId = 1L,
            expression = "食べる",
            reading = "たべる",
            definitionTags = null,
            rules = null,
            score = 0,
            glossary = listOf(GlossaryEntry.TextDefinition("to eat;\n  to live on")),
        )

        val gloss = DictionarySearchScreenModel.extractPrimaryGloss(listOf(term))
        assertEquals("to eat; to live on", gloss)

        val card = DictionarySearchScreenModel.buildGroupedTermCard(
            terms = listOf(term),
            query = "りんごを食べた",
            highlightRange = 4 to 7,
            termMetaMap = emptyMap(),
            dictionaries = listOf(dict),
        )
        assertEquals("食べる", card.expression)
        assertEquals("たべる", card.reading)
        assertEquals("りんごを食べた", card.sentence)
        assertEquals("食べた", card.sentenceSurface)
    }
}
