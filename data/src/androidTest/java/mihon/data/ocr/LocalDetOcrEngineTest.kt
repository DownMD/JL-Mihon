package mihon.data.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.ai.edge.litert.Environment
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LocalDetOcrEngineTest {

    @Test
    fun runsLocalDetectorAndMeasuresLatencyAndMemory() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(
            "Expected data/src/main/assets/ocr_det/model.tflite to be bundled",
            LocalDetOcrEngine.isModelAssetPresent(context),
        )

        val bitmap = InstrumentationRegistry.getInstrumentation().context.assets.open("Test1.png").use {
            BitmapFactory.decodeStream(it)
        }
        assertTrue("Failed to load test bitmap", bitmap != null)
        bitmap!!

        val rt = Runtime.getRuntime()
        rt.gc()
        val beforeNativeBytes = Debug.getNativeHeapAllocatedSize()
        val beforeJavaBytes = rt.totalMemory() - rt.freeMemory()

        val env = Environment.create()
        val engine = LocalDetOcrEngine(context, env)
        try {
            val initStart = System.nanoTime()
            engine.ensureInitialized()
            val coldInitMs = (System.nanoTime() - initStart) / 1_000_000

            val detectStart = System.nanoTime()
            val boxes = engine.detectTextRegions(bitmap)
            val totalMs = (System.nanoTime() - detectStart) / 1_000_000

            val afterNativeBytes = Debug.getNativeHeapAllocatedSize()
            val afterJavaBytes = rt.totalMemory() - rt.freeMemory()
            val nativeDeltaMb = (afterNativeBytes - beforeNativeBytes) / (1024.0 * 1024.0)
            val javaDeltaMb = (afterJavaBytes - beforeJavaBytes) / (1024.0 * 1024.0)

            Log.i(
                TAG,
                "RESULT image=${bitmap.width}x${bitmap.height} coldInitMs=$coldInitMs totalMs=$totalMs " +
                    "boxes=${boxes.size} nativeDeltaMb=${"%.2f".format(nativeDeltaMb)} " +
                    "javaDeltaMb=${"%.2f".format(javaDeltaMb)}",
            )
            boxes.forEachIndexed { idx, box ->
                Log.i(
                    TAG,
                    "BOX[$idx] l=${"%.4f".format(box.left)} t=${"%.4f".format(box.top)} " +
                        "r=${"%.4f".format(box.right)} b=${"%.4f".format(box.bottom)}",
                )
                assertTrue(
                    "Box $idx left/right invalid: $box",
                    box.left in 0f..1f && box.right in 0f..1f && box.left < box.right,
                )
                assertTrue(
                    "Box $idx top/bottom invalid: $box",
                    box.top in 0f..1f && box.bottom in 0f..1f && box.top < box.bottom,
                )
            }
        } finally {
            engine.close()
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    companion object {
        private const val TAG = "LocalDetOcrEngineTest"
    }
}
