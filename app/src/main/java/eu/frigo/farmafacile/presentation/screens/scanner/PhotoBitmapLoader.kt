package eu.frigo.farmafacile.presentation.screens.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayInputStream

/**
 * Safe photo loader for barcode decoding on real Android devices (including Android 16 HDR JPEGs):
 * - Reads the URI stream once into memory (compatible with single-read ContentProviders)
 * - Applies EXIF orientation (90°/180°/270°) so portrait/landscape camera photos are upright
 * - Forces software [Bitmap.Config.ARGB_8888] (prevents HARDWARE / RGBA_F16 crashes in getPixels())
 * - Preserves full crisp resolution up to [MAX_DECODE_SIDE_PX] (3072px) without harsh 2x subsampling
 */
object PhotoBitmapLoader {

    private const val MAX_DECODE_SIDE_PX = 3072
    private const val MAX_IMAGE_BYTES = 25 * 1024 * 1024 // 25 MB safety cap

    fun loadFromUri(context: Context, uri: Uri): Bitmap? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                val raw = stream.readBytes()
                if (raw.isEmpty() || raw.size > MAX_IMAGE_BYTES) return@runCatching null
                raw
            } ?: return@runCatching null

            decodeFromBytes(bytes)
        }.getOrNull()
    }

    fun decodeFromBytes(bytes: ByteArray, maxSide: Int = MAX_DECODE_SIDE_PX): Bitmap? {
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        var sampleSize = 1
        while (longest > 0 && longest / sampleSize > maxSide) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null

        val rotationDegrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }

        if (rotationDegrees == 0f) return decoded

        val matrix = Matrix().apply { postRotate(rotationDegrees) }
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) {
            decoded.recycle()
        }
        return rotated
    }
}
