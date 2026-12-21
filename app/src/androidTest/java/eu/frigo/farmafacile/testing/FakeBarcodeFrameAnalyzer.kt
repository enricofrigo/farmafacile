package eu.frigo.farmafacile.testing

import androidx.camera.core.ImageProxy
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzer
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import java.util.concurrent.atomic.AtomicReference

/**
 * Deterministic fake barcode analyzer for end-to-end scanner tests without a physical camera.
 */
class FakeBarcodeFrameAnalyzer : BarcodeFrameAnalyzer {
    private val queuedBarcode = AtomicReference<String?>(null)

    fun enqueueBarcode(rawValue: String) {
        queuedBarcode.set(rawValue)
    }

    override fun analyze(imageProxy: ImageProxy, onBarcodeDetected: (String) -> Unit) {
        try {
            val next = queuedBarcode.getAndSet(null)
            if (!next.isNullOrBlank()) {
                onBarcodeDetected(next)
            }
        } finally {
            imageProxy.close()
        }
    }

    override fun close() = Unit
}

class FakeBarcodeFrameAnalyzerFactory(
    val analyzer: FakeBarcodeFrameAnalyzer = FakeBarcodeFrameAnalyzer()
) : BarcodeFrameAnalyzerFactory {
    override fun create(): BarcodeFrameAnalyzer = analyzer
}
