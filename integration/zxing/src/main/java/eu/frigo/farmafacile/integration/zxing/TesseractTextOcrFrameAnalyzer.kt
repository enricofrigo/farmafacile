package eu.frigo.farmafacile.integration.zxing

import androidx.camera.core.ImageProxy
import com.googlecode.tesseract.android.TessBaseAPI
import eu.frigo.farmafacile.core.scanner.EmbossedTextPreprocessor
import eu.frigo.farmafacile.core.scanner.TextOcrFrameAnalyzer
import eu.frigo.farmafacile.core.scanner.TextOcrFrameAnalyzerFactory
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

/**
 * 100% FOSS offline camera OCR frame analyzer backed by Tesseract4Android (Apache 2.0)
 * for the `fdroid` flavor.
 *
 * Focuses on the central expiry strip ROI, restricts recognition to pharmaceutical date/label
 * characters, and alternates between standard luminance and embossed-enhanced contrast frames.
 */
class TesseractTextOcrFrameAnalyzer(
    private val dataManager: TesseractDataManager
) : TextOcrFrameAnalyzer {

    private val lock = Any()
    private val closed = AtomicBoolean(false)
    private val lastProcessedAtMs = AtomicLong(0L)
    private val frameCounter = AtomicInteger(0)
    private var tessApi: TessBaseAPI? = null

    private fun getOrInitApi(): TessBaseAPI? {
        if (closed.get()) return null
        tessApi?.let { return it }
        return runCatching {
            val dataPath = dataManager.ensureDataPath()
            TessBaseAPI().apply {
                val ok = init(dataPath, TesseractDataManager.LANGUAGE)
                if (!ok) {
                    recycle()
                    return null
                }
                pageSegMode = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
                setVariable(TessBaseAPI.VAR_CHAR_WHITELIST, EXPIRY_CHAR_WHITELIST)
            }.also { tessApi = it }
        }.getOrNull()
    }

    override fun analyze(imageProxy: ImageProxy, onTextDetected: (String) -> Unit) {
        val now = System.currentTimeMillis()
        if (closed.get() || now - lastProcessedAtMs.get() < MIN_FRAME_INTERVAL_MS) {
            imageProxy.close()
            return
        }
        lastProcessedAtMs.set(now)

        val luma = EmbossedTextPreprocessor.extractContiguousYPlane(imageProxy)
        val rotation = imageProxy.imageInfo.rotationDegrees
        imageProxy.close()

        if (luma == null) return

        val roi = EmbossedTextPreprocessor.rotateAndCropCentralRoi(luma, rotation)
        val useEmbossed = (frameCounter.getAndIncrement() % 2 == 1)
        val processed = if (useEmbossed) {
            EmbossedTextPreprocessor.enhanceEmbossedLuma(roi)
        } else {
            roi
        }

        val bitmap = EmbossedTextPreprocessor.lumaToBitmap(processed)
        try {
            val recognized = synchronized(lock) {
                val api = getOrInitApi() ?: return@synchronized null
                api.setImage(bitmap)
                val text = api.utF8Text
                api.clear()
                text
            }
            if (!recognized.isNullOrBlank()) {
                onTextDetected(recognized)
            }
        } catch (_: Exception) {
            // Swallow transient OCR frame errors so the camera pipeline stays alive
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            synchronized(lock) {
                runCatching { tessApi?.recycle() }
                tessApi = null
            }
        }
    }

    companion object {
        private const val MIN_FRAME_INTERVAL_MS = 420L
        const val EXPIRY_CHAR_WHITELIST =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz./-: "
    }
}

class TesseractTextOcrFrameAnalyzerFactory @Inject constructor(
    private val dataManager: TesseractDataManager
) : TextOcrFrameAnalyzerFactory {
    override fun create(): TextOcrFrameAnalyzer = TesseractTextOcrFrameAnalyzer(dataManager)
}
