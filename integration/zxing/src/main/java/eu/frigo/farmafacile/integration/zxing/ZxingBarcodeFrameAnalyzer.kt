package eu.frigo.farmafacile.integration.zxing

import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzer
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import javax.inject.Inject

/**
 * Pure JVM luminance decoder backed by ZXing (Apache 2.0, 100% FOSS).
 * Supports GS1 DataMatrix, QR, EAN-13/8, UPC, Code 128, Code 39 and ITF.
 */
class ZxingLuminanceDecoder {

    private val reader = MultiFormatReader().apply {
        val hints: Map<DecodeHintType, Any> = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(
                BarcodeFormat.DATA_MATRIX,
                BarcodeFormat.QR_CODE,
                BarcodeFormat.EAN_13,
                BarcodeFormat.EAN_8,
                BarcodeFormat.UPC_A,
                BarcodeFormat.UPC_E,
                BarcodeFormat.CODE_128,
                BarcodeFormat.CODE_39,
                BarcodeFormat.ITF
            ),
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.ALSO_INVERTED to true,
            DecodeHintType.ASSUME_GS1 to true
        )
        setHints(hints)
    }

    fun decode(
        yPlane: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int = 0
    ): String? {
        if (width <= 0 || height <= 0 || yPlane.size < width * height) return null

        val (data, w, h) = when (rotationDegrees) {
            90 -> Triple(rotate90(yPlane, width, height), height, width)
            180 -> Triple(rotate180(yPlane, width, height), width, height)
            270 -> Triple(rotate270(yPlane, width, height), height, width)
            else -> Triple(yPlane, width, height)
        }

        // Pass 1: High-priority central ROI crop (70% of frame) for fast DataMatrix & Code 32 decoding
        if (w >= 64 && h >= 64) {
            val roiW = (w * 7) / 10
            val roiH = (h * 7) / 10
            val left = (w - roiW) / 2
            val top = (h - roiH) / 2
            val roiSource = PlanarYUVLuminanceSource(
                data,
                w,
                h,
                left,
                top,
                roiW,
                roiH,
                false
            )
            val roiResult = tryDecode(BinaryBitmap(HybridBinarizer(roiSource)))
                ?: tryDecode(BinaryBitmap(GlobalHistogramBinarizer(roiSource)))
            if (roiResult != null) return roiResult
        }

        // Pass 2: Full-frame fallback
        val fullSource = PlanarYUVLuminanceSource(
            data,
            w,
            h,
            0,
            0,
            w,
            h,
            false
        )

        return tryDecode(BinaryBitmap(HybridBinarizer(fullSource)))
            ?: tryDecode(BinaryBitmap(GlobalHistogramBinarizer(fullSource)))
    }

    private fun tryDecode(bitmap: BinaryBitmap): String? {
        return try {
            reader.decodeWithState(bitmap).text
        } catch (_: NotFoundException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    private fun rotate90(src: ByteArray, width: Int, height: Int): ByteArray {
        val dst = ByteArray(width * height)
        var i = 0
        for (x in 0 until width) {
            for (y in height - 1 downTo 0) {
                dst[i++] = src[y * width + x]
            }
        }
        return dst
    }

    private fun rotate180(src: ByteArray, width: Int, height: Int): ByteArray {
        val size = width * height
        val dst = ByteArray(size)
        for (i in 0 until size) {
            dst[size - 1 - i] = src[i]
        }
        return dst
    }

    private fun rotate270(src: ByteArray, width: Int, height: Int): ByteArray {
        val dst = ByteArray(width * height)
        var i = 0
        for (x in width - 1 downTo 0) {
            for (y in 0 until height) {
                dst[i++] = src[y * width + x]
            }
        }
        return dst
    }
}

class ZxingBarcodeFrameAnalyzer : BarcodeFrameAnalyzer {

    private val decoder = ZxingLuminanceDecoder()

    override fun analyze(imageProxy: ImageProxy, onBarcodeDetected: (String) -> Unit) {
        try {
            val plane = imageProxy.planes.firstOrNull() ?: return
            val width = imageProxy.width
            val height = imageProxy.height
            val yPlane = extractContiguousYPlane(
                buffer = plane.buffer,
                width = width,
                height = height,
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride
            )
            val result = decoder.decode(
                yPlane = yPlane,
                width = width,
                height = height,
                rotationDegrees = imageProxy.imageInfo.rotationDegrees
            )
            if (!result.isNullOrBlank()) {
                onBarcodeDetected(result)
            }
        } finally {
            imageProxy.close()
        }
    }

    override fun close() {
        // Pure JVM reader requires no native resource teardown
    }

    private fun extractContiguousYPlane(
        buffer: java.nio.ByteBuffer,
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
}

class ZxingBarcodeFrameAnalyzerFactory @Inject constructor() : BarcodeFrameAnalyzerFactory {
    override fun create(): BarcodeFrameAnalyzer = ZxingBarcodeFrameAnalyzer()
}
