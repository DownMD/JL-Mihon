package mihon.domain.ocr.exception

import java.io.FileNotFoundException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

sealed class OcrException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class InitializationFailureReason {
        NETWORK_ERROR,
        MISSING_MODEL,
        ENGINE_ERROR,
    }

    class InitializationError(cause: Throwable? = null) : OcrException("OCR engine failed to initialize", cause) {
        fun classifyFailureReason(): InitializationFailureReason {
            val allCauses = generateSequence<Throwable>(cause) { it.cause } +
                suppressed.asSequence().flatMap { s -> generateSequence(s) { it.cause } }

            for (error in allCauses) {
                if (
                    error is UnknownHostException ||
                    error is ConnectException ||
                    error is SocketTimeoutException ||
                    error.javaClass.name == "android.system.GaiException" ||
                    error.message?.contains("Unable to resolve host", ignoreCase = true) == true ||
                    error.message?.contains("EAI_NODATA", ignoreCase = true) == true
                ) {
                    return InitializationFailureReason.NETWORK_ERROR
                }
                if (
                    error is FileNotFoundException ||
                    error.message?.contains("asset", ignoreCase = true) == true
                ) {
                    return InitializationFailureReason.MISSING_MODEL
                }
            }
            return InitializationFailureReason.ENGINE_ERROR
        }
    }

    class DetectionUnavailable(cause: Throwable? = null) : OcrException("OCR detection model is unavailable", cause)
    class ConnectionError(cause: Throwable? = null) : OcrException("Failed to process: unable to connect", cause)
}
