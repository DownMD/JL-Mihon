package eu.kanade.tachiyomi.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import mihon.data.ocr.OcrRepositoryImpl
import mihon.domain.ocr.model.OcrImage
import mihon.domain.ocr.model.OcrModel
import mihon.domain.ocr.model.OcrScanPriority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineOcrEndToEndTest {

    @Test
    fun offlineScanPageUsesLocalDetectorAndFastRecognizerAndCachesResult() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext

            // Confirm all 3 model assets are bundled inside app.yomihon.dev
            val detAssets = context.assets.list("ocr_det")?.toSet() ?: emptySet()
            assertTrue("Missing ocr_det/model.tflite", "model.tflite" in detAssets)
            val fastAssets = context.assets.list("ocr_fast")?.toSet() ?: emptySet()
            assertTrue("Missing ocr_fast/encoder.tflite", "encoder.tflite" in fastAssets)
            assertTrue("Missing ocr_fast/decoder.tflite", "decoder.tflite" in fastAssets)

            // Force FAST local OCR with fallback strictly disabled (zero network calls)
            val prefs = context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)
            prefs.edit()
                .putString("pref_ocr_model", OcrModel.FAST.name)
                .putBoolean("pref_use_fallback_models", false)
                .commit()

            val bitmap = createSyntheticJapaneseMangaPage(1000, 1400)
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val ocrImage = OcrImage(bitmap.width, bitmap.height, pixels)
            bitmap.recycle()

            val repo = OcrRepositoryImpl(context)
            try {
                val chapterId = 999999L
                val pageIndex = 0
                val start = System.nanoTime()
                val result = repo.scanPage(
                    chapterId = chapterId,
                    pageIndex = pageIndex,
                    image = ocrImage,
                    priority = OcrScanPriority.NORMAL,
                )
                val elapsedMs = (System.nanoTime() - start) / 1_000_000

                Log.i(
                    TAG,
                    "E2E_RESULT model=${result.ocrModel} elapsedMs=$elapsedMs " +
                        "regions=${result.regions.size} text='${result.text}'",
                )
                result.regions.forEach { r ->
                    Log.i(
                        TAG,
                        "REGION[${r.order}] orient=${r.textOrientation} " +
                            "box=(${"%.3f".format(r.boundingBox.left)},${"%.3f".format(r.boundingBox.top)}," +
                            "${"%.3f".format(r.boundingBox.right)},${"%.3f".format(r.boundingBox.bottom)}) " +
                            "text='${r.text}'",
                    )
                }

                assertEquals("Expected local FAST model, not cloud fallback", OcrModel.FAST, result.ocrModel)

                val cached = repo.getCachedPage(chapterId, pageIndex)
                assertTrue("Expected result cached in ocr_cache.db", cached != null)
                assertEquals(OcrModel.FAST, cached!!.ocrModel)
                assertEquals(result.regions.size, cached.regions.size)
                Log.i(
                    TAG,
                    "CACHE_VERIFIED chapterId=$chapterId pageIndex=$pageIndex cachedRegions=${cached.regions.size}",
                )
            } finally {
                repo.cleanup()
            }
        }
    }

    private fun createSyntheticJapaneseMangaPage(width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 48f
            textAlign = Paint.Align.CENTER
        }

        // Panel border
        canvas.drawRect(60f, 60f, width - 60f, height - 60f, borderPaint)

        // Horizontal speech bubble (top-right)
        val bubble1 = RectF(460f, 180f, 900f, 460f)
        canvas.drawOval(bubble1, fillPaint)
        canvas.drawOval(bubble1, borderPaint)
        canvas.drawText("今日は", bubble1.centerX(), bubble1.centerY() - 20f, textPaint)
        canvas.drawText("いい天気だ", bubble1.centerX(), bubble1.centerY() + 45f, textPaint)

        // Vertical speech bubble (left)
        val bubble2 = RectF(160f, 560f, 400f, 1180f)
        canvas.drawOval(bubble2, fillPaint)
        canvas.drawOval(bubble2, borderPaint)
        val chars = listOf("大", "丈", "夫", "で", "す", "か")
        var y = 690f
        for (ch in chars) {
            canvas.drawText(ch, bubble2.centerX(), y, textPaint)
            y += 66f
        }

        return bmp
    }

    companion object {
        private const val TAG = "OfflineOcrEndToEndTest"
    }
}
