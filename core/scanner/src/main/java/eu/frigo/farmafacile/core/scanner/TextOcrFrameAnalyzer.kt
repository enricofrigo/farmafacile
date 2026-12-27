package eu.frigo.farmafacile.core.scanner

import androidx.camera.core.ImageProxy

/**
 * Abstraction for a camera frame OCR analyzer, allowing flavor-specific
 * implementations (e.g., Google ML Kit Text Recognition for Play vs. Tesseract FOSS for F-Droid).
 */
interface TextOcrFrameAnalyzer : AutoCloseable {
    /**
     * Processes [imageProxy] (typically focusing on the central expiry strip ROI)
     * and invokes [onTextDetected] when non-blank text is recognized.
     * Implementations are always responsible for closing [imageProxy].
     */
    fun analyze(imageProxy: ImageProxy, onTextDetected: (String) -> Unit)
}

/**
 * Factory creating a scoped [TextOcrFrameAnalyzer] instance per scanner session.
 */
fun interface TextOcrFrameAnalyzerFactory {
    fun create(): TextOcrFrameAnalyzer
}
