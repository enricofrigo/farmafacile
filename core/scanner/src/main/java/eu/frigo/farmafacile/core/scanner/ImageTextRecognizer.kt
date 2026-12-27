package eu.frigo.farmafacile.core.scanner

import android.graphics.Bitmap

/**
 * Flavor-pluggable OCR recognizer that extracts printed or embossed text
 * (such as `SCAD 05/2027` or `EXP 2028/03`) from a static photo [Bitmap].
 */
interface ImageTextRecognizer {
    suspend fun recognizeText(bitmap: Bitmap): String
}
