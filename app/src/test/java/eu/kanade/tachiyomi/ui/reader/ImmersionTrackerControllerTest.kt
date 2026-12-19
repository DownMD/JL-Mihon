package eu.kanade.tachiyomi.ui.reader

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mihon.domain.companion.service.JapaneseLearningPreferences
import mihon.domain.immersion.model.DailyImmersionStats
import mihon.domain.immersion.repository.ImmersionStatsRepository
import mihon.domain.ocr.model.OcrBoundingBox
import mihon.domain.ocr.model.OcrImage
import mihon.domain.ocr.model.OcrModel
import mihon.domain.ocr.model.OcrPageResult
import mihon.domain.ocr.model.OcrRegion
import mihon.domain.ocr.model.OcrScanPriority
import mihon.domain.ocr.model.OcrTextOrientation
import mihon.domain.ocr.repository.OcrRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

@OptIn(ExperimentalCoroutinesApi::class)
class ImmersionTrackerControllerTest {

    private fun fakePage(chapterId: Long, pageIndex: Int): ReaderPage {
        val dbChapter = eu.kanade.tachiyomi.data.database.models.ChapterImpl().apply {
            id = chapterId
        }
        val readerChapter = ReaderChapter(dbChapter)
        return ReaderPage(index = pageIndex).apply {
            chapter = readerChapter
        }
    }

    private fun jpSource(): Source = mockk(relaxed = true) {
        every { lang } returns "ja"
    }

    private fun ocrPage(chapterId: Long, pageIndex: Int, text: String): OcrPageResult = OcrPageResult(
        chapterId = chapterId,
        pageIndex = pageIndex,
        ocrModel = OcrModel.FAST,
        imageWidth = 1000,
        imageHeight = 1400,
        regions = listOf(
            OcrRegion(
                order = 0,
                text = text,
                boundingBox = OcrBoundingBox(0.1f, 0.1f, 0.3f, 0.3f),
                textOrientation = OcrTextOrientation.Vertical,
            ),
        ),
    )

    private fun createController(
        scope: TestScope,
        ocrRepo: FakeOcrRepository,
        statsRepo: FakeImmersionStatsRepository,
        trackingEnabled: Boolean = true,
    ): ImmersionTrackerController {
        val prefs = JapaneseLearningPreferences(InMemoryPrefStore())
        prefs.trackImmersionStatsEnabled().set(trackingEnabled)
        return ImmersionTrackerController(
            japaneseLearningPreferences = prefs,
            ocrRepository = ocrRepo,
            immersionStatsRepository = statsRepo,
            scope = scope.backgroundScope,
            clockMs = { 0L },
            todayEpochDay = { 20_000L },
        )
    }

    @Test
    fun `records characters only after 3s dwell and deduplicates page`() = runTest {
        val ocrRepo = FakeOcrRepository().apply {
            put(ocrPage(1L, 0, "今日はいい天気だ")) // 8 JP chars
        }
        val statsRepo = FakeImmersionStatsRepository()
        val controller = createController(this, ocrRepo, statsRepo)
        val source = jpSource()
        val page = fakePage(1L, 0)

        controller.onPageSelected(page, source)
        advanceTimeBy(2_999L)
        runCurrent()
        assertEquals(0, statsRepo.pagesRecorded)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, statsRepo.pagesRecorded)
        assertEquals(8L, statsRepo.charsRecorded)
        assertEquals(3_000L, statsRepo.timeRecorded)

        // Flip back to same page in same session -> must not double count
        controller.onPageSelected(fakePage(1L, 1), source)
        controller.onPageSelected(page, source)
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(1, statsRepo.pagesRecorded)
        assertEquals(8L, statsRepo.charsRecorded)
    }

    @Test
    fun `onStop cancels pending dwell timer`() = runTest {
        val ocrRepo = FakeOcrRepository().apply {
            put(ocrPage(1L, 0, "こんにちは"))
        }
        val statsRepo = FakeImmersionStatsRepository()
        val controller = createController(this, ocrRepo, statsRepo)

        controller.onPageSelected(fakePage(1L, 0), jpSource())
        advanceTimeBy(1_500L)
        controller.onStop()
        advanceTimeBy(5_000L)
        runCurrent()

        assertEquals(0, statsRepo.pagesRecorded)
    }

    @Test
    fun `waits for cachedPageUpdates when ocr finishes after dwell`() = runTest {
        val ocrRepo = FakeOcrRepository()
        val statsRepo = FakeImmersionStatsRepository()
        val controller = createController(this, ocrRepo, statsRepo)

        controller.onPageSelected(fakePage(1L, 2), jpSource())
        advanceTimeBy(3_500L)
        runCurrent()
        assertEquals(0, statsRepo.pagesRecorded)

        ocrRepo.putAndEmit(ocrPage(1L, 2, "ありがとう")) // 5 chars
        runCurrent()
        assertEquals(1, statsRepo.pagesRecorded)
        assertEquals(5L, statsRepo.charsRecorded)
    }

    @Test
    fun `lookup recording deduplicates eventKey and respects toggle`() = runTest {
        val ocrRepo = FakeOcrRepository()
        val statsRepo = FakeImmersionStatsRepository()
        val controller = createController(this, ocrRepo, statsRepo)

        controller.onLookupRecorded("d1:食べる|たべる")
        controller.onLookupRecorded("d1:食べる|たべる")
        controller.onLookupRecorded("d2:食べる|たべる")
        runCurrent()
        assertEquals(2L, statsRepo.lookupsRecorded)

        val disabledStats = FakeImmersionStatsRepository()
        val disabledController = createController(this, ocrRepo, disabledStats, trackingEnabled = false)
        disabledController.onLookupRecorded("d1:猫|ねこ")
        runCurrent()
        assertEquals(0L, disabledStats.lookupsRecorded)
    }

    private class FakeOcrRepository : OcrRepository {
        private val pages = mutableMapOf<Pair<Long, Int>, OcrPageResult>()
        private val _cachedPageUpdates = MutableSharedFlow<Pair<Long, Int>>(extraBufferCapacity = 8)
        override val cachedPageUpdates: SharedFlow<Pair<Long, Int>> = _cachedPageUpdates.asSharedFlow()

        fun put(result: OcrPageResult) {
            pages[result.chapterId to result.pageIndex] = result
        }

        suspend fun putAndEmit(result: OcrPageResult) {
            put(result)
            _cachedPageUpdates.emit(result.chapterId to result.pageIndex)
        }

        override suspend fun getCachedPage(chapterId: Long, pageIndex: Int): OcrPageResult? =
            pages[chapterId to pageIndex]

        override suspend fun recognizeText(image: OcrImage): String = ""
        override suspend fun scanPage(
            chapterId: Long,
            pageIndex: Int,
            image: OcrImage,
            priority: OcrScanPriority,
        ): OcrPageResult = error("unused")
        override suspend fun getCachedChapterIds(chapterIds: Collection<Long>): Set<Long> = emptySet()
        override suspend fun clearCachedChapter(chapterId: Long) {}
        override suspend fun clearCache() {}
        override suspend fun getCacheSizeBytes(): Long = 0L
        override suspend fun <T> withScanSession(block: suspend () -> T): T = block()
        override fun cleanup() {}
    }

    private class FakeImmersionStatsRepository : ImmersionStatsRepository {
        var pagesRecorded = 0
        var charsRecorded = 0L
        var timeRecorded = 0L
        var lookupsRecorded = 0L

        override suspend fun incrementPage(dateEpochDay: Long, charactersRead: Long, readingTimeMs: Long) {
            pagesRecorded++
            charsRecorded += charactersRead
            timeRecorded += readingTimeMs
        }

        override suspend fun incrementLookups(dateEpochDay: Long, delta: Long) {
            lookupsRecorded += delta
        }

        override suspend fun getStatsInRange(startEpochDay: Long, endEpochDay: Long): List<DailyImmersionStats> =
            emptyList()

        override suspend fun getActiveDaysDescending(maxEpochDay: Long): List<Long> = emptyList()
        override suspend fun getTotalLookups(): Long = lookupsRecorded
    }

    private class InMemoryPrefStore : PreferenceStore {
        private val map = mutableMapOf<String, Any>()
        override fun getString(key: String, defaultValue: String): Preference<String> = pref(key, defaultValue)
        override fun getLong(key: String, defaultValue: Long): Preference<Long> = pref(key, defaultValue)
        override fun getInt(key: String, defaultValue: Int): Preference<Int> = pref(key, defaultValue)
        override fun getFloat(key: String, defaultValue: Float): Preference<Float> = pref(key, defaultValue)
        override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> = pref(key, defaultValue)
        override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
            pref(key, defaultValue)
        override fun <T> getObjectFromString(
            key: String,
            defaultValue: T,
            serializer: (T) -> String,
            deserializer: (String) -> T,
        ): Preference<T> = pref(key, defaultValue)
        override fun <T> getObjectFromInt(
            key: String,
            defaultValue: T,
            serializer: (T) -> Int,
            deserializer: (Int) -> T,
        ): Preference<T> = pref(key, defaultValue)
        override fun <T> getObjectSetFromStringSet(
            key: String,
            defaultValue: Set<T>,
            serializer: (T) -> String,
            deserializer: (String) -> T?,
        ): Preference<Set<T>> = pref(key, defaultValue)
        override fun getAll(): Map<String, *> = map.toMap()

        @Suppress("UNCHECKED_CAST")
        private fun <T> pref(key: String, defaultValue: T): Preference<T> {
            val flow = MutableStateFlow((map[key] as? T) ?: defaultValue)
            return object : Preference<T> {
                override fun key(): String = key
                override fun get(): T = flow.value
                override fun set(value: T) {
                    if (value != null) map[key] = value
                    flow.value = value
                }
                override fun isSet(): Boolean = key in map
                override fun delete() {
                    map.remove(key)
                    flow.value = defaultValue
                }
                override fun defaultValue(): T = defaultValue
                override fun changes(): Flow<T> = flow
                override fun stateIn(scope: kotlinx.coroutines.CoroutineScope): StateFlow<T> = flow
            }
        }
    }
}
