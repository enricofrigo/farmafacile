package eu.frigo.farmafacile.core.scanner

import androidx.camera.core.ImageProxy

/**
 * Abstraction for a camera frame barcode analyzer, allowing flavor-specific
 * implementations (e.g., Google ML Kit for Play vs. ZXing/FOSS for F-Droid).
 */
interface BarcodeFrameAnalyzer : AutoCloseable {
    /**
     * Processes [imageProxy] and invokes [onBarcodeDetected] with the raw value if a barcode is found.
     * Implementations are always responsible for closing [imageProxy].
     */
    fun analyze(imageProxy: ImageProxy, onBarcodeDetected: (String) -> Unit)

    /**
     * Processes [imageProxy] and invokes [onBarcodesDetected] with all distinct non-blank barcode
     * values detected in the same camera frame (e.g., Code 32 + IPZS DataMatrix + GS1 DataMatrix).
     * Implementations are always responsible for closing [imageProxy].
     */
    fun analyzeBatch(imageProxy: ImageProxy, onBarcodesDetected: (List<String>) -> Unit) {
        analyze(imageProxy) { single ->
            if (single.isNotBlank()) {
                onBarcodesDetected(listOf(single))
            }
        }
    }
}

/**
 * Factory creating a scoped [BarcodeFrameAnalyzer] instance per scanner session.
 */
fun interface BarcodeFrameAnalyzerFactory {
    fun create(): BarcodeFrameAnalyzer
}
