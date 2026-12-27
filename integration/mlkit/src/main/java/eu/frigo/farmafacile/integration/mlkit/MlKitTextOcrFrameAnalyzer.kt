package eu.frigo.farmafacile.integration.mlkit

import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import eu.frigo.farmafacile.core.scanner.EmbossedTextPreprocessor
import eu.frigo.farmafacile.core.scanner.TextOcrFrameAnalyzer
import eu.frigo.farmafacile.core.scanner.TextOcrFrameAnalyzerFactory
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

/**
 * Google ML Kit Latin Text Recognizer frame analyzer for the `play` flavor.
 *
 * Focuses on the central expiry strip ROI and alternates between raw luminance and
 * embossed-enhanced contrast frames to read both printed ink and debossed/embossed dates.
 */
class MlKitTextOcrFrameAnalyzer : TextOcrFrameAnalyzer {

    private val textRecognizer: TextRecognizer =
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val lastProcessedAtMs = AtomicLong(0L)
    private val frameCounter = AtomicInteger(0)

    override fun analyze(imageProxy: ImageProxy, onTextDetected: (String) -> Unit) {
        val now = System.currentTimeMillis()
        if (now - lastProcessedAtMs.get() < MIN_FRAME_INTERVAL_MS) {
            imageProxy.close()
            return
        }
        lastProcessedAtMs.set(now)

        val luma = EmbossedTextPreprocessor.extractContiguousYPlane(imageProxy)
        val rotation = imageProxy.imageInfo.rotationDegrees
        imageProxy.close()

        if (luma == null) return

        val roi = EmbossedTextPreprocessor.rotateAndCropCentralRoi(luma, rotation)
        val useEmbossedEnhancement = (frameCounter.getAndIncrement() % 2 == 1)
        val processed = if (useEmbossedEnhancement) {
            EmbossedTextPreprocessor.enhanceEmbossedLuma(roi)
        } else {
            roi
        }

        val bitmap: Bitmap = EmbossedTextPreprocessor.lumaToBitmap(processed)
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        textRecognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val text = visionText.text
                if (text.isNotBlank()) {
                    onTextDetected(text)
                }
            }
            .addOnCompleteListener {
                bitmap.recycle()
            }
    }

    override fun close() {
        textRecognizer.close()
    }

    companion object {
        private const val MIN_FRAME_INTERVAL_MS = 280L
    }
}

class MlKitTextOcrFrameAnalyzerFactory @Inject constructor() : TextOcrFrameAnalyzerFactory {
    override fun create(): TextOcrFrameAnalyzer = MlKitTextOcrFrameAnalyzer()
}
