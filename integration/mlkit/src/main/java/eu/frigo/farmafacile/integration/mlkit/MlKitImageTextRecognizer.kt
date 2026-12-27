package eu.frigo.farmafacile.integration.mlkit

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import eu.frigo.farmafacile.core.scanner.EmbossedTextPreprocessor
import eu.frigo.farmafacile.core.scanner.ImageTextRecognizer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

/**
 * Static photo OCR recognizer backed by Google ML Kit Text Recognition (`play` flavor).
 * Runs both on the original photo (best for printed ink) and on an embossed-enhanced
 * grayscale pass (best for inkless stamped expiry dates), merging both outputs.
 */
@Singleton
class MlKitImageTextRecognizer @Inject constructor() : ImageTextRecognizer {

    override suspend fun recognizeText(bitmap: Bitmap): String {
        val software = EmbossedTextPreprocessor.ensureSoftwareArgb8888(bitmap)
        val working = EmbossedTextPreprocessor.downscaleIfNeeded(software, maxSidePx = 1600)
        val recycleSoftware = software !== bitmap
        val recycleWorking = working !== software

        return try {
            val originalText = runSinglePass(working)
            val enhanced = EmbossedTextPreprocessor.enhanceBitmapForEmbossedOcr(working, maxSidePx = 1400)
            val enhancedText = try {
                runSinglePass(enhanced)
            } finally {
                enhanced.recycle()
            }
            listOf(originalText, enhancedText)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString("\n")
        } finally {
            if (recycleWorking) working.recycle()
            if (recycleSoftware) software.recycle()
        }
    }

    private suspend fun runSinglePass(bitmap: Bitmap): String = suspendCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(inputImage)
            .addOnSuccessListener { result ->
                recognizer.close()
                cont.resume(result.text.orEmpty())
            }
            .addOnFailureListener { err ->
                recognizer.close()
                cont.resumeWithException(err)
            }
    }
}
