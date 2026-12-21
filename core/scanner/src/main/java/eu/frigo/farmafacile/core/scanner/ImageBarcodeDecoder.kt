package eu.frigo.farmafacile.core.scanner

import android.graphics.Bitmap

/**
 * Flavor-pluggable decoder that extracts all pharmaceutical barcodes (GS1 DataMatrix,
 * Italian Code 32 / Code 39, EAN-13/8, Code 128, QR) from a static photo [Bitmap].
 *
 * Returning multiple values allows merging complementary codes on the same package
 * (e.g., GS1 DataMatrix with GTIN/expiry/lot + Italian Code 32 optical stamp with AIC/MINSAN).
 */
interface ImageBarcodeDecoder {
    suspend fun decodeFromBitmap(bitmap: Bitmap): List<String>
}
