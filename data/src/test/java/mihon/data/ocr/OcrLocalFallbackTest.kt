package mihon.data.ocr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import mihon.domain.ocr.exception.OcrException
import mihon.domain.ocr.model.OcrModel
import mihon.domain.ocr.model.OcrPageResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OcrLocalFallbackTest {

    private val glensResult = OcrPageResult(
        chapterId = 1L,
        pageIndex = 0,
        ocrModel = OcrModel.GLENS,
        imageWidth = 100,
        imageHeight = 100,
        regions = emptyList(),
    )

    @Test
    fun fallsBackOnDetectionUnavailableWhenEnabled() = runTest {
        var fallbackLogged = false
        var fallbackCalls = 0

        val result = OcrRepositoryImpl.runLocalWithFallback(
            useFallback = { true },
            onFallback = { fallbackLogged = true },
            scanLocal = { throw OcrException.DetectionUnavailable() },
            scanFallback = {
                fallbackCalls++
                glensResult
            },
        )

        assertTrue(fallbackLogged)
        assertEquals(1, fallbackCalls)
        assertEquals(OcrModel.GLENS, result.ocrModel)
    }

    @Test
    fun fallsBackOnInitializationErrorWhenEnabled() = runTest {
        var fallbackLogged = false
        var fallbackCalls = 0

        val result = OcrRepositoryImpl.runLocalWithFallback(
            useFallback = { true },
            onFallback = { fallbackLogged = true },
            scanLocal = { throw OcrException.InitializationError() },
            scanFallback = {
                fallbackCalls++
                glensResult
            },
        )

        assertTrue(fallbackLogged)
        assertEquals(1, fallbackCalls)
        assertEquals(OcrModel.GLENS, result.ocrModel)
    }

    @Test
    fun rethrowsDetectionUnavailableAndInitializationErrorWhenFallbackDisabled() = runTest {
        var fallbackCalls = 0

        val detError = OcrException.DetectionUnavailable()
        val caughtDet = try {
            OcrRepositoryImpl.runLocalWithFallback(
                useFallback = { false },
                onFallback = { fallbackCalls++ },
                scanLocal = { throw detError },
                scanFallback = {
                    fallbackCalls++
                    glensResult
                },
            )
            null
        } catch (e: OcrException.DetectionUnavailable) {
            e
        }
        assertSame(detError, caughtDet)

        val initError = OcrException.InitializationError()
        val caughtInit = try {
            OcrRepositoryImpl.runLocalWithFallback(
                useFallback = { false },
                onFallback = { fallbackCalls++ },
                scanLocal = { throw initError },
                scanFallback = {
                    fallbackCalls++
                    glensResult
                },
            )
            null
        } catch (e: OcrException.InitializationError) {
            e
        }
        assertSame(initError, caughtInit)
        assertEquals(0, fallbackCalls)
    }

    @Test
    fun doesNotInterceptConnectionErrorOrCancellationException() = runTest {
        var fallbackCalls = 0

        val connError = OcrException.ConnectionError()
        val caughtConn = try {
            OcrRepositoryImpl.runLocalWithFallback(
                useFallback = { true },
                onFallback = { fallbackCalls++ },
                scanLocal = { throw connError },
                scanFallback = {
                    fallbackCalls++
                    glensResult
                },
            )
            null
        } catch (e: OcrException.ConnectionError) {
            e
        }
        assertSame(connError, caughtConn)

        val cancelError = CancellationException("cancelled")
        val caughtCancel = try {
            OcrRepositoryImpl.runLocalWithFallback(
                useFallback = { true },
                onFallback = { fallbackCalls++ },
                scanLocal = { throw cancelError },
                scanFallback = {
                    fallbackCalls++
                    glensResult
                },
            )
            null
        } catch (e: CancellationException) {
            e
        }
        assertSame(cancelError, caughtCancel)
        assertEquals(0, fallbackCalls)
    }

    @Test
    fun classifyFailureReasonDistinguishesNetworkMissingModelAndEngineErrors() {
        val networkError = OcrException.InitializationError(java.net.UnknownHostException("Unable to resolve host"))
        assertEquals(
            OcrException.InitializationFailureReason.NETWORK_ERROR,
            networkError.classifyFailureReason(),
        )

        val missingModelError = OcrException.InitializationError(
            java.io.FileNotFoundException("ocr_fast/encoder.tflite"),
        )
        assertEquals(
            OcrException.InitializationFailureReason.MISSING_MODEL,
            missingModelError.classifyFailureReason(),
        )

        val engineError = OcrException.InitializationError(IllegalStateException("LiteRT init failed"))
        assertEquals(
            OcrException.InitializationFailureReason.ENGINE_ERROR,
            engineError.classifyFailureReason(),
        )

        assertEquals(
            OcrException.InitializationFailureReason.ENGINE_ERROR,
            OcrException.InitializationError().classifyFailureReason(),
        )
    }
}
