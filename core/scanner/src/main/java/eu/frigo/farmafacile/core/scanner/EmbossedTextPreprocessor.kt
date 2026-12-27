package eu.frigo.farmafacile.core.scanner

import android.graphics.Bitmap
import android.os.Build
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer

/**
 * Shared image preprocessing utilities optimized for pharmaceutical expiry dates
 * printed or embossed (stamped without ink) on cardboard boxes.
 *
 * Uses O(1)-per-pixel integral-image local background subtraction + robust percentile
 * contrast stretching to neutralize uneven lighting and make shallow embossed shadows
 * clearly legible to both ML Kit Text Recognition and Tesseract OCR.
 */
object EmbossedTextPreprocessor {

    data class LumaFrame(
        val data: ByteArray,
        val width: Int,
        val height: Int
    )

    /**
     * Extracts a contiguous Y-luminance plane from a CameraX [ImageProxy].
     */
    fun extractContiguousYPlane(imageProxy: ImageProxy): LumaFrame? {
        val plane = imageProxy.planes.firstOrNull() ?: return null
        val width = imageProxy.width
        val height = imageProxy.height
        if (width <= 0 || height <= 0) return null
        val data = extractContiguousYPlane(
            buffer = plane.buffer,
            width = width,
            height = height,
            rowStride = plane.rowStride,
            pixelStride = plane.pixelStride
        )
        return LumaFrame(data, width, height)
    }

    fun extractContiguousYPlane(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): ByteArray {
        buffer.rewind()
        val output = ByteArray(width * height)
        if (pixelStride == 1 && rowStride == width) {
            buffer.get(output, 0, output.size)
            return output
        }
        val rowBuffer = ByteArray(rowStride)
        var outIndex = 0
        for (row in 0 until height) {
            val remaining = buffer.remaining()
            if (remaining <= 0) break
            val bytesToRead = minOf(rowStride, remaining)
            buffer.get(rowBuffer, 0, bytesToRead)
            if (pixelStride == 1) {
                val copyLen = minOf(width, bytesToRead)
                System.arraycopy(rowBuffer, 0, output, outIndex, copyLen)
                outIndex += width
            } else {
                for (col in 0 until width) {
                    val srcPos = col * pixelStride
                    output[outIndex++] = if (srcPos < bytesToRead) rowBuffer[srcPos] else 0
                }
            }
        }
        return output
    }

    /**
     * Rotates [luma] upright according to [rotationDegrees] and crops a central horizontal ROI
     * matching the on-screen expiry strip viewfinder.
     */
    fun rotateAndCropCentralRoi(
        luma: LumaFrame,
        rotationDegrees: Int,
        widthFraction: Float = 0.88f,
        heightFraction: Float = 0.40f
    ): LumaFrame {
        val rotated = rotateLuma(luma, rotationDegrees)
        val roiW = (rotated.width * widthFraction).toInt().coerceIn(32, rotated.width)
        val roiH = (rotated.height * heightFraction).toInt().coerceIn(32, rotated.height)
        val startX = (rotated.width - roiW) / 2
        val startY = (rotated.height - roiH) / 2

        val cropped = ByteArray(roiW * roiH)
        for (y in 0 until roiH) {
            val srcOffset = (startY + y) * rotated.width + startX
            System.arraycopy(rotated.data, srcOffset, cropped, y * roiW, roiW)
        }
        return LumaFrame(cropped, roiW, roiH)
    }

    fun rotateLuma(luma: LumaFrame, rotationDegrees: Int): LumaFrame {
        val src = luma.data
        val w = luma.width
        val h = luma.height
        return when (((rotationDegrees % 360) + 360) % 360) {
            90 -> {
                val dst = ByteArray(w * h)
                var i = 0
                for (x in 0 until w) {
                    for (y in h - 1 downTo 0) {
                        dst[i++] = src[y * w + x]
                    }
                }
                LumaFrame(dst, h, w)
            }
            180 -> {
                val size = w * h
                val dst = ByteArray(size)
                for (i in 0 until size) {
                    dst[size - 1 - i] = src[i]
                }
                LumaFrame(dst, w, h)
            }
            270 -> {
                val dst = ByteArray(w * h)
                var i = 0
                for (x in w - 1 downTo 0) {
                    for (y in 0 until h) {
                        dst[i++] = src[y * w + x]
                    }
                }
                LumaFrame(dst, h, w)
            }
            else -> luma
        }
    }

    /**
     * Enhances shallow embossed / low-contrast text by subtracting a local box-mean background
     * (via summed-area table) and applying robust 2%..98% percentile contrast stretching.
     */
    fun enhanceEmbossedLuma(luma: LumaFrame): LumaFrame {
        val w = luma.width
        val h = luma.height
        if (w < 8 || h < 8) return luma

        // 1. Build summed-area table (integral image) of size (w+1) x (h+1)
        val stride = w + 1
        val integral = LongArray(stride * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0L
            val srcRow = y * w
            val dstRow = (y + 1) * stride
            val prevRow = y * stride
            for (x in 0 until w) {
                rowSum += (luma.data[srcRow + x].toInt() and 0xFF)
                integral[dstRow + x + 1] = integral[prevRow + x + 1] + rowSum
            }
        }

        // 2. Local background subtraction (radius adapts to image height, clamped 7..25 px)
        val radius = (minOf(w, h) / 14).coerceIn(7, 25)
        val centered = IntArray(w * h)
        val histogram = IntArray(512)

        for (y in 0 until h) {
            val y0 = (y - radius).coerceAtLeast(0)
            val y1 = (y + radius).coerceAtMost(h - 1)
            val rowOff = y * w
            val topOff = y0 * stride
            val botOff = (y1 + 1) * stride
            for (x in 0 until w) {
                val x0 = (x - radius).coerceAtLeast(0)
                val x1 = (x + radius).coerceAtMost(w - 1)
                val area = (x1 - x0 + 1) * (y1 - y0 + 1)
                val sum = integral[botOff + x1 + 1] -
                    integral[topOff + x1 + 1] -
                    integral[botOff + x0] +
                    integral[topOff + x0]
                val localMean = (sum / area).toInt()
                val pixel = luma.data[rowOff + x].toInt() and 0xFF
                // Shift diff (-255..+255) into 0..510 bucket
                val shifted = (pixel - localMean + 255).coerceIn(0, 510)
                centered[rowOff + x] = shifted
                histogram[shifted]++
            }
        }

        // 3. Robust 2%..98% percentile stretch to map subtle embossed shadows into full 0..255 contrast
        val total = w * h
        val lowTarget = (total * 0.02f).toInt().coerceAtLeast(1)
        val highTarget = (total * 0.98f).toInt().coerceAtMost(total - 1)

        var acc = 0
        var lowVal = 0
        for (i in histogram.indices) {
            acc += histogram[i]
            if (acc >= lowTarget) {
                lowVal = i
                break
            }
        }
        acc = 0
        var highVal = 510
        for (i in histogram.indices) {
            acc += histogram[i]
            if (acc >= highTarget) {
                highVal = i
                break
            }
        }

        val span = (highVal - lowVal).coerceAtLeast(8)
        val enhanced = ByteArray(total)
        for (i in 0 until total) {
            val normalized = ((centered[i] - lowVal) * 255) / span
            enhanced[i] = normalized.coerceIn(0, 255).toByte()
        }
        return LumaFrame(enhanced, w, h)
    }

    /**
     * Converts a grayscale [LumaFrame] into an [Bitmap.Config.ARGB_8888] bitmap suitable for OCR.
     */
    fun lumaToBitmap(luma: LumaFrame): Bitmap {
        val count = luma.width * luma.height
        val pixels = IntArray(count)
        for (i in 0 until count) {
            val v = luma.data[i].toInt() and 0xFF
            pixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return Bitmap.createBitmap(pixels, luma.width, luma.height, Bitmap.Config.ARGB_8888)
    }

    /**
     * Converts a static photo [Bitmap] into an embossed-enhanced grayscale [Bitmap]
     * (downscaling large camera photos first for fast processing).
     */
    fun enhanceBitmapForEmbossedOcr(bitmap: Bitmap, maxSidePx: Int = 1400): Bitmap {
        val software = ensureSoftwareArgb8888(bitmap)
        val scaled = downscaleIfNeeded(software, maxSidePx)
        val recycleSoftware = software !== bitmap
        val recycleScaled = scaled !== software

        return try {
            val w = scaled.width
            val h = scaled.height
            val pixels = IntArray(w * h)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)
            val luma = ByteArray(w * h)
            for (i in pixels.indices) {
                val rgb = pixels[i]
                val r = (rgb shr 16) and 0xFF
                val g = (rgb shr 8) and 0xFF
                val b = rgb and 0xFF
                luma[i] = ((77 * r + 150 * g + 29 * b) shr 8).coerceIn(0, 255).toByte()
            }
            val enhanced = enhanceEmbossedLuma(LumaFrame(luma, w, h))
            lumaToBitmap(enhanced)
        } finally {
            if (recycleScaled) scaled.recycle()
            if (recycleSoftware) software.recycle()
        }
    }

    fun ensureSoftwareArgb8888(bitmap: Bitmap): Bitmap {
        val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        return if (isHardware || bitmap.config != Bitmap.Config.ARGB_8888) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        } else {
            bitmap
        }
    }

    fun downscaleIfNeeded(bitmap: Bitmap, maxSidePx: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longest = maxOf(w, h)
        if (longest <= maxSidePx || w <= 0 || h <= 0) return bitmap
        val scale = maxSidePx.toFloat() / longest.toFloat()
        val targetW = (w * scale).toInt().coerceAtLeast(1)
        val targetH = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }
}
