package eu.frigo.farmafacile.integration.mlkit

import android.graphics.Bitmap
import android.os.Build
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import eu.frigo.farmafacile.core.scanner.ImageBarcodeDecoder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

@Singleton
class MlKitImageBarcodeDecoder @Inject constructor() : ImageBarcodeDecoder {

    private val options = BarcodeScannerOptions.Builder()
        .setBarcodeFormats(
            Barcode.FORMAT_DATA_MATRIX,
            Barcode.FORMAT_CODE_39,
            Barcode.FORMAT_EAN_13,
            Barcode.FORMAT_EAN_8,
            Barcode.FORMAT_CODE_128,
            Barcode.FORMAT_QR_CODE
        )
        .build()

    override suspend fun decodeFromBitmap(bitmap: Bitmap): List<String> = suspendCoroutine { cont ->
        val safeBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        } else {
            bitmap
        }
        val shouldRecycle = safeBitmap !== bitmap
        val scanner = BarcodeScanning.getClient(options)
        val image = InputImage.fromBitmap(safeBitmap, 0)
        scanner.process(image)
            .addOnSuccessListener { barcodes ->
                val values = barcodes.mapNotNull { it.rawValue?.takeIf(String::isNotBlank) }.distinct()
                scanner.close()
                if (shouldRecycle) safeBitmap.recycle()
                cont.resume(values)
            }
            .addOnFailureListener { e ->
                scanner.close()
                if (shouldRecycle) safeBitmap.recycle()
                cont.resumeWithException(e)
            }
    }
}
