package eu.frigo.farmafacile.integration.zxing

import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import eu.frigo.farmafacile.core.scanner.EmbossedTextPreprocessor
import eu.frigo.farmafacile.core.scanner.ImageTextRecognizer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 100% FOSS offline static photo OCR recognizer backed by Tesseract4Android (`fdroid` flavor).
 * Runs both on the downscaled original photo and on an embossed-enhanced grayscale copy.
 */
@Singleton
class TesseractImageTextRecognizer @Inject constructor(
    private val dataManager: TesseractDataManager
) : ImageTextRecognizer {

    override suspend fun recognizeText(bitmap: Bitmap): String {
        val software = EmbossedTextPreprocessor.ensureSoftwareArgb8888(bitmap)
        val working = EmbossedTextPreprocessor.downscaleIfNeeded(software, maxSidePx = 1400)
        val recycleSoftware = software !== bitmap
        val recycleWorking = working !== software

        val dataPath = dataManager.ensureDataPath()
        val api = TessBaseAPI()
        return try {
            val initialized = api.init(dataPath, TesseractDataManager.LANGUAGE)
            if (!initialized) return ""
            api.pageSegMode = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
            api.setVariable(
                TessBaseAPI.VAR_CHAR_WHITELIST,
                TesseractTextOcrFrameAnalyzer.EXPIRY_CHAR_WHITELIST
            )

            api.setImage(working)
            val originalText = api.utF8Text.orEmpty()
            api.clear()

            val enhanced = EmbossedTextPreprocessor.enhanceBitmapForEmbossedOcr(working, maxSidePx = 1400)
            val enhancedText = try {
                api.setImage(enhanced)
                val txt = api.utF8Text.orEmpty()
                api.clear()
                txt
            } finally {
                enhanced.recycle()
            }

            listOf(originalText, enhancedText)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString("\n")
        } finally {
            runCatching { api.recycle() }
            if (recycleWorking) working.recycle()
            if (recycleSoftware) software.recycle()
        }
    }
}
