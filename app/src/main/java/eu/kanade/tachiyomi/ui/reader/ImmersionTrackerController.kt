package eu.kanade.tachiyomi.ui.reader

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.domain.companion.service.JapaneseLearningPreferences
import mihon.domain.immersion.repository.ImmersionStatsRepository
import mihon.domain.immersion.service.JapaneseCharacterCounter
import mihon.domain.ocr.repository.OcrRepository
import tachiyomi.core.common.util.system.logcat
import tachiyomi.source.local.LocalSource
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

class ImmersionTrackerController(
    private val japaneseLearningPreferences: JapaneseLearningPreferences,
    private val ocrRepository: OcrRepository,
    private val immersionStatsRepository: ImmersionStatsRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val todayEpochDay: () -> Long = { LocalDate.now().toEpochDay() },
) {
    private val countedPages = ConcurrentHashMap.newKeySet<Pair<Long, Int>>()
    private val recordedLookupKeys = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var activeChapterId: Long? = null

    private var dwellJob: Job? = null

    fun onActiveChapterChanged(newChapterId: Long?) {
        if (newChapterId == null || newChapterId == activeChapterId) return
        activeChapterId = newChapterId
        recordedLookupKeys.clear()
    }

    fun onPageSelected(page: ReaderPage, source: Source?) {
        cancelDwellJob()
        if (page is InsertPage) return
        if (!japaneseLearningPreferences.trackImmersionStatsEnabled().get()) return
        if (!isEligibleSource(source)) return

        val chapterId = page.chapter.chapter.id ?: return
        val pageIndex = page.index
        val key = chapterId to pageIndex
        if (key in countedPages) return

        dwellJob = scope.launch {
            try {
                delay(DWELL_THRESHOLD_MS)
                var ocrResult = ocrRepository.getCachedPage(chapterId, pageIndex)
                if (ocrResult == null) {
                    ocrRepository.cachedPageUpdates.first { it.first == chapterId && it.second == pageIndex }
                    ocrResult = ocrRepository.getCachedPage(chapterId, pageIndex)
                }
                val text = ocrResult?.text ?: return@launch
                val chars = JapaneseCharacterCounter.count(text)
                if (chars <= 0) return@launch

                if (countedPages.add(key)) {
                    immersionStatsRepository.incrementPage(
                        dateEpochDay = todayEpochDay(),
                        charactersRead = chars.toLong(),
                        readingTimeMs = DWELL_THRESHOLD_MS,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Immersion tracking must never interrupt reading.
                logcat(LogPriority.WARN, e) { "Failed to record immersion stats" }
            }
        }
    }

    fun onLookupRecorded(eventKey: String) {
        if (!japaneseLearningPreferences.trackImmersionStatsEnabled().get()) return
        if (!recordedLookupKeys.add(eventKey)) return

        scope.launch {
            try {
                immersionStatsRepository.incrementLookups(
                    dateEpochDay = todayEpochDay(),
                    delta = 1L,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Immersion tracking must never interrupt reading.
                logcat(LogPriority.WARN, e) { "Failed to record immersion stats" }
            }
        }
    }

    fun onStop() {
        cancelDwellJob()
    }

    fun cleanup() {
        cancelDwellJob()
        recordedLookupKeys.clear()
        scope.cancel()
    }

    private fun cancelDwellJob() {
        dwellJob?.cancel()
        dwellJob = null
    }

    private fun isEligibleSource(source: Source?): Boolean {
        if (source == null) return false
        return source is LocalSource || source.lang == "ja"
    }

    companion object {
        internal const val DWELL_THRESHOLD_MS = 3_000L
    }
}
