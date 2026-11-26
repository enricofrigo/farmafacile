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
}

/**
 * Factory creating a scoped [BarcodeFrameAnalyzer] instance per scanner session.
 */
fun interface BarcodeFrameAnalyzerFactory {
    fun create(): BarcodeFrameAnalyzer
}
