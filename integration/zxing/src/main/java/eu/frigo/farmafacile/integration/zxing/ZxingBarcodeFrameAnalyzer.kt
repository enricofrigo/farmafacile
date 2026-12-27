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
import com.google.zxing.datamatrix.DataMatrixReader
import com.google.zxing.multi.GenericMultipleBarcodeReader
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzer
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import javax.inject.Inject

/**
 * Pure JVM luminance decoder backed by ZXing (Apache 2.0, 100% FOSS).
 * Supports GS1 DataMatrix, IPZS Optical Stamp DataMatrix, QR, EAN-13/8, UPC, Code 128 and Code 39 (Code 32).
 *
 * Intentionally omits ITF because Italian optical stamps use ITF-10 exclusively for the secondary
 * package serial barcode, and ZXing's ITF reader frequently emits partial 6/8-digit false reads.
 */
class ZxingLuminanceDecoder {

    private val decodeHints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(
            BarcodeFormat.DATA_MATRIX,
            BarcodeFormat.QR_CODE,
            BarcodeFormat.EAN_13,
            BarcodeFormat.EAN_8,
            BarcodeFormat.UPC_A,
            BarcodeFormat.UPC_E,
            BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39
        ),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to true,
        DecodeHintType.ASSUME_GS1 to true
    )

    private val dataMatrixHints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to true,
        DecodeHintType.ASSUME_GS1 to true
    )

    private val reader = MultiFormatReader().apply {
        setHints(decodeHints)
    }
    private val multiReader = GenericMultipleBarcodeReader(MultiFormatReader())
    private val dataMatrixReader = DataMatrixReader()

    fun decode(
        yPlane: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int = 0
    ): String? {
        return decodeAll(yPlane, width, height, rotationDegrees).firstOrNull()
    }

    /**
     * Decodes all distinct barcodes visible in the luminance frame (e.g., Code 39 + IPZS DataMatrix
     * + GS1 DataMatrix on the same pharmaceutical package).
     */
    fun decodeAll(
        yPlane: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int = 0
    ): List<String> {
        if (width <= 0 || height <= 0 || yPlane.size < width * height) return emptyList()

        val (data, w, h) = when (rotationDegrees) {
            90 -> Triple(rotate90(yPlane, width, height), height, width)
            180 -> Triple(rotate180(yPlane, width, height), width, height)
            270 -> Triple(rotate270(yPlane, width, height), height, width)
            else -> Triple(yPlane, width, height)
        }

        val found = linkedSetOf<String>()

        // Pass 1: High-priority central ROI crop (70% of frame) for fast multi-barcode decoding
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
            collectFromSource(roiSource, found)
            if (found.any { it.length >= 15 }) {
                return found.toList()
            }
        }

        // Pass 2: Full-frame multi-barcode pass (catches codes outside the central 70% ROI)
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
        collectFromSource(fullSource, found)

        // Pass 3: If we found a short 1D barcode (e.g. Code 39) without a 2D DataMatrix yet,
        // probe centered & half-frame regions with DataMatrixReader so an off-center DataMatrix
        // (left side of IPZS stamp, or top/bottom of box) is never shadowed by the 1D barcode.
        if (found.isNotEmpty() && found.none { it.length >= 15 } && w >= 64 && h >= 64) {
            probeCompanionDataMatrix(data, w, h)?.let { found.add(it) }
        }
        return found.toList()
    }

    private fun probeCompanionDataMatrix(data: ByteArray, w: Int, h: Int): String? {
        val halfH = (h * 6) / 10
        val halfW = (w * 6) / 10
        val regions = arrayOf(
            intArrayOf(0, 0, w, h),
            intArrayOf(0, 0, w, halfH),
            intArrayOf(0, h - halfH, w, halfH),
            intArrayOf(0, 0, halfW, h),
            intArrayOf(w - halfW, 0, halfW, h)
        )
        for (rect in regions) {
            val sub = PlanarYUVLuminanceSource(data, w, h, rect[0], rect[1], rect[2], rect[3], false)
            val dm = tryDataMatrix(BinaryBitmap(HybridBinarizer(sub)))
            if (dm != null) return dm
        }
        return null
    }

    private fun collectFromSource(source: PlanarYUVLuminanceSource, out: MutableSet<String>) {
        val hybrid = BinaryBitmap(HybridBinarizer(source))
        val multiHybrid = tryDecodeMultiple(hybrid)
        if (multiHybrid.isNotEmpty()) {
            out.addAll(multiHybrid)
            return
        }
        val singleHybrid = tryDecodeSingle(hybrid)
        if (singleHybrid != null) {
            out.add(singleHybrid)
            return
        }

        val global = BinaryBitmap(GlobalHistogramBinarizer(source))
        val multiGlobal = tryDecodeMultiple(global)
        if (multiGlobal.isNotEmpty()) {
            out.addAll(multiGlobal)
            return
        }
        tryDecodeSingle(global)?.let { out.add(it) }
    }

    private fun tryDecodeMultiple(bitmap: BinaryBitmap): List<String> {
        return try {
            multiReader.decodeMultiple(bitmap, decodeHints)
                .mapNotNull { it.text?.takeIf(String::isNotBlank) }
                .distinct()
        } catch (_: NotFoundException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun tryDecodeSingle(bitmap: BinaryBitmap): String? {
        return try {
            reader.decodeWithState(bitmap).text?.takeIf(String::isNotBlank)
        } catch (_: NotFoundException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    private fun tryDataMatrix(bitmap: BinaryBitmap): String? {
        return try {
            dataMatrixReader.decode(bitmap, dataMatrixHints).text?.takeIf(String::isNotBlank)
        } catch (_: NotFoundException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            dataMatrixReader.reset()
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
        analyzeBatch(imageProxy) { values ->
            for (raw in values) {
                onBarcodeDetected(raw)
            }
        }
    }

    override fun analyzeBatch(imageProxy: ImageProxy, onBarcodesDetected: (List<String>) -> Unit) {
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
            val results = decoder.decodeAll(
                yPlane = yPlane,
                width = width,
                height = height,
                rotationDegrees = imageProxy.imageInfo.rotationDegrees
            )
            if (results.isNotEmpty()) {
                onBarcodesDetected(results)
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
