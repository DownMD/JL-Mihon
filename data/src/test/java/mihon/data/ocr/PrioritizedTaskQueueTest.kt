package mihon.data.ocr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PrioritizedTaskQueueTest {

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun highPriorityTaskRunsBeforeQueuedNormalTask() = runTest {
        val events = mutableListOf<String>()
        val holdFirstTask = CompletableDeferred<Unit>()
        val queue = PrioritizedTaskQueue(backgroundScope)

        val first = async {
            queue.submit(PrioritizedTaskQueue.Priority.NORMAL) {
                events += "normal-1-start"
                holdFirstTask.await()
                events += "normal-1-end"
            }
        }
        advanceUntilIdle()

        val second = async {
            queue.submit(PrioritizedTaskQueue.Priority.NORMAL) {
                events += "normal-2"
            }
        }
        val highPriority = async {
            queue.submit(PrioritizedTaskQueue.Priority.HIGH) {
                events += "high"
            }
        }

        holdFirstTask.complete(Unit)

        first.await()
        highPriority.await()
        second.await()

        assertEquals(
            listOf("normal-1-start", "normal-1-end", "high", "normal-2"),
            events,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun highPriorityTaskRunsBeforeLaterPageScanChunks() = runTest {
        val events = mutableListOf<String>()
        val holdFirstChunk = CompletableDeferred<Unit>()
        val queue = PrioritizedTaskQueue(backgroundScope)

        val pageScan = async {
            queue.submit(PrioritizedTaskQueue.Priority.NORMAL) {
                events += "region-1-start"
                holdFirstChunk.await()
                events += "region-1-end"
            }

            queue.submit(PrioritizedTaskQueue.Priority.NORMAL) {
                events += "region-2"
            }
        }

        advanceUntilIdle()

        val recognizeText = async {
            queue.submit(PrioritizedTaskQueue.Priority.HIGH) {
                events += "recognize-text"
            }
        }

        holdFirstChunk.complete(Unit)

        pageScan.await()
        recognizeText.await()

        assertTrue(events.indexOf("recognize-text") < events.indexOf("region-2"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun highAndNormalTasksRunBeforeLowPriorityAndIdleFiresAfterAllDrain() = runTest {
        val events = mutableListOf<String>()
        val holdFirstTask = CompletableDeferred<Unit>()
        var idleCount = 0
        val queue = PrioritizedTaskQueue(backgroundScope) {
            idleCount++
        }

        val first = async {
            queue.submit(PrioritizedTaskQueue.Priority.NORMAL) {
                events += "normal-1-start"
                holdFirstTask.await()
                events += "normal-1-end"
            }
        }
        advanceUntilIdle()

        val low = async {
            queue.submit(PrioritizedTaskQueue.Priority.LOW) {
                events += "low"
            }
        }
        val normal = async {
            queue.submit(PrioritizedTaskQueue.Priority.NORMAL) {
                events += "normal-2"
            }
        }
        val high = async {
            queue.submit(PrioritizedTaskQueue.Priority.HIGH) {
                events += "high"
            }
        }
        advanceUntilIdle()

        holdFirstTask.complete(Unit)

        first.await()
        high.await()
        normal.await()
        low.await()
        advanceUntilIdle()

        assertEquals(
            listOf("normal-1-start", "normal-1-end", "high", "normal-2", "low"),
            events,
        )
        assertEquals(1, idleCount)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cancelledQueuedLowPriorityTaskIsSkippedOnDequeue() = runTest {
        val events = mutableListOf<String>()
        val holdFirstTask = CompletableDeferred<Unit>()
        val queue = PrioritizedTaskQueue(backgroundScope)

        val first = async {
            queue.submit(PrioritizedTaskQueue.Priority.NORMAL) {
                events += "first-start"
                holdFirstTask.await()
                events += "first-end"
            }
        }
        advanceUntilIdle()

        val cancelledLow = async {
            queue.submit(PrioritizedTaskQueue.Priority.LOW) {
                events += "should-not-run"
            }
        }
        val activeLow = async {
            queue.submit(PrioritizedTaskQueue.Priority.LOW) {
                events += "active-low"
            }
        }
        advanceUntilIdle()

        cancelledLow.cancel()
        advanceUntilIdle()

        holdFirstTask.complete(Unit)
        first.await()
        activeLow.await()

        assertEquals(
            listOf("first-start", "first-end", "active-low"),
            events,
        )
    }
}
