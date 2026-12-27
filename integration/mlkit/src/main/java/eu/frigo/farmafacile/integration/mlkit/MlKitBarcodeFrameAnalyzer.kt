package eu.frigo.farmafacile.integration.mlkit

import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzer
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import javax.inject.Inject

class MlKitBarcodeFrameAnalyzer : BarcodeFrameAnalyzer {

    private val barcodeScanner: BarcodeScanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_DATA_MATRIX,
                Barcode.FORMAT_CODE_39,
                Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_EAN_8,
                Barcode.FORMAT_CODE_128,
                Barcode.FORMAT_QR_CODE
            )
            .build()
    )

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy, onBarcodeDetected: (String) -> Unit) {
        analyzeBatch(imageProxy) { values ->
            for (raw in values) {
                onBarcodeDetected(raw)
            }
        }
    }

    @OptIn(ExperimentalGetImage::class)
    override fun analyzeBatch(imageProxy: ImageProxy, onBarcodesDetected: (List<String>) -> Unit) {
        val mediaImage = imageProxy.image
        if (mediaImage != null) {
            val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
            barcodeScanner.process(image)
                .addOnSuccessListener { barcodes ->
                    val values = barcodes
                        .mapNotNull { it.rawValue?.takeIf(String::isNotBlank) }
                        .distinct()
                    if (values.isNotEmpty()) {
                        onBarcodesDetected(values)
                    }
                }
                .addOnCompleteListener {
                    imageProxy.close()
                }
        } else {
            imageProxy.close()
        }
    }

    override fun close() {
        barcodeScanner.close()
    }
}

class MlKitBarcodeFrameAnalyzerFactory @Inject constructor() : BarcodeFrameAnalyzerFactory {
    override fun create(): BarcodeFrameAnalyzer = MlKitBarcodeFrameAnalyzer()
}
