package eu.frigo.farmafacile.integration.zxing

import android.graphics.Bitmap
import android.os.Build
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.datamatrix.DataMatrixReader
import eu.frigo.farmafacile.core.scanner.ImageBarcodeDecoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure JVM / FOSS (Apache 2.0) multi-region, multi-scale, multi-orientation barcode decoder
 * for static smartphone photographs.
 *
 * Runs BOTH:
 * 1. [ZxingLuminanceDecoder] (`MultiFormatReader`) for 1D/2D codes (Code 39 / Code 32, EAN, Code 128, QR, DataMatrix)
 * 2. A dedicated [DataMatrixReader] over a tight overlapping grid so a nearby 1D Code 32 barcode
 *    never short-circuits detection of a small GS1 DataMatrix on the same package!
 */
@Singleton
class ZxingImageBarcodeDecoder @Inject constructor() : ImageBarcodeDecoder {

    private val multiDecoder = ZxingLuminanceDecoder()
    private val dataMatrixReader = DataMatrixReader()
    private val dataMatrixHints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to true,
        DecodeHintType.ASSUME_GS1 to true
    )

    override suspend fun decodeFromBitmap(bitmap: Bitmap): List<String> {
        val softwareBitmap = ensureSoftwareArgb8888(bitmap)
        val workingBitmap = downscaleIfNeeded(softwareBitmap, maxSide = MAX_DECODE_SIDE_PX)
        val shouldRecycleSoftware = softwareBitmap !== bitmap
        val shouldRecycleWorking = workingBitmap !== softwareBitmap

        return try {
            val found = linkedSetOf<String>()

            // Pass 1: Full crisp resolution (up to 2400px) — 1D/2D + dedicated DataMatrix grid
            scanBitmap(workingBitmap, rotationDegrees = 0, contrastStretch = false, found = found)

            // Pass 2: Downscaled pass (1200px) if we haven't found both a DataMatrix and a 1D code yet
            val hasGs1Like = found.any { it.length > 14 }
            if ((!hasGs1Like || found.isEmpty()) && maxOf(workingBitmap.width, workingBitmap.height) > FALLBACK_SCALE_SIDE_PX) {
                val smaller = downscaleIfNeeded(workingBitmap, maxSide = FALLBACK_SCALE_SIDE_PX)
                try {
                    scanBitmap(smaller, rotationDegrees = 0, contrastStretch = false, found = found)
                    if (found.isEmpty()) {
                        scanBitmap(smaller, rotationDegrees = 0, contrastStretch = true, found = found)
                    }
                    if (found.isEmpty()) {
                        scanBitmap(smaller, rotationDegrees = 90, contrastStretch = false, found = found)
                    }
                } finally {
                    if (smaller !== workingBitmap) smaller.recycle()
                }
            }

            // Pass 3: Contrast stretch & 90° rotation fallback on working bitmap if still empty
            if (found.isEmpty()) {
                scanBitmap(workingBitmap, rotationDegrees = 0, contrastStretch = true, found = found)
            }
            if (found.isEmpty()) {
                scanBitmap(workingBitmap, rotationDegrees = 90, contrastStretch = false, found = found)
            }

            found.toList()
        } finally {
            if (shouldRecycleWorking) workingBitmap.recycle()
            if (shouldRecycleSoftware) softwareBitmap.recycle()
        }
    }

    private fun scanBitmap(
        bitmap: Bitmap,
        rotationDegrees: Int,
        contrastStretch: Boolean,
        found: MutableSet<String>
    ) {
        val fullW = bitmap.width
        val fullH = bitmap.height
        if (fullW <= 0 || fullH <= 0) return

        val fullPixels = IntArray(fullW * fullH)
        bitmap.getPixels(fullPixels, 0, fullW, 0, 0, fullW, fullH)

        // 1. Broad regions with MultiFormatReader (Code 39 / Code 32, EAN, Code 128, QR, DataMatrix)
        val broadRegions = listOf(
            Region(0.0, 0.0, 1.0, 1.0),
            Region(0.0, 0.0, 1.0, 0.55),
            Region(0.0, 0.45, 1.0, 0.55),
            Region(0.45, 0.0, 0.55, 0.55),
            Region(0.0, 0.0, 0.55, 0.55),
            Region(0.45, 0.45, 0.55, 0.55),
            Region(0.0, 0.45, 0.55, 0.55)
        )

        for (region in broadRegions) {
            val (yPlane, w, h) = extractRegionYPlane(fullPixels, fullW, fullH, region, contrastStretch)
            val decoded = multiDecoder.decode(yPlane, w, h, rotationDegrees = rotationDegrees)
            if (!decoded.isNullOrBlank()) {
                found.add(decoded)
            }
        }

        // 2. Dedicated DataMatrixReader using 2D gradient-peak localization + fallback grid.
        // ZXing's WhiteRectangleDetector starts from the CENTER of the crop; placing the
        // candidate DataMatrix dead-center avoids locking onto adjacent printed text or 1D barcodes.
        val alreadyHasDataMatrix = found.any { it.length > 14 }
        if (!alreadyHasDataMatrix && rotationDegrees == 0) {
            val fullLuma = extractRegionLuminance(fullPixels, fullW, 0, 0, fullW, fullH, contrastStretch = false)
            val peaks = findDataMatrixCandidateCenters(fullLuma, fullW, fullH, maxPeaks = 12)
            val minSide = minOf(fullW, fullH)
            val cropSizes = listOf((minSide * 0.22).toInt(), (minSide * 0.36).toInt())

            outer@ for ((cx, cy) in peaks) {
                for (side in cropSizes) {
                    val half = side / 2
                    val startX = (cx - half).coerceIn(0, (fullW - side).coerceAtLeast(0))
                    val startY = (cy - half).coerceIn(0, (fullH - side).coerceAtLeast(0))
                    val w = side.coerceAtMost(fullW - startX)
                    val h = side.coerceAtMost(fullH - startY)
                    if (w < 32 || h < 32) continue

                    val cropY = extractRegionLuminance(fullPixels, fullW, startX, startY, w, h, contrastStretch = false)
                    val dm = decodeDataMatrixOnly(cropY, w, h)
                        ?: decodeDataMatrixOnly(
                            extractRegionLuminance(fullPixels, fullW, startX, startY, w, h, contrastStretch = true),
                            w,
                            h
                        )
                    if (!dm.isNullOrBlank()) {
                        found.add(dm)
                        if (dm.length > 14) break@outer
                    }
                }
            }
        }
    }

    /**
     * Locates compact 2D high-gradient regions (DataMatrix / QR) by computing a coarse
     * `min(gx, gy)` edge-activity map. 1D barcodes have high `gx` but near-zero `gy`,
     * whereas 2D matrix codes have high gradients in BOTH directions.
     */
    private fun findDataMatrixCandidateCenters(
        luma: ByteArray,
        width: Int,
        height: Int,
        maxPeaks: Int
    ): List<Pair<Int, Int>> {
        val cellSize = (maxOf(width, height) / 48).coerceIn(12, 48)
        val gridW = width / cellSize
        val gridH = height / cellSize
        if (gridW < 3 || gridH < 3) return listOf(width / 2 to height / 2)

        val rawScores = LongArray(gridW * gridH)
        for (gyIdx in 0 until gridH) {
            val y0 = gyIdx * cellSize
            val yEnd = (y0 + cellSize - 2).coerceAtMost(height - 3)
            for (gxIdx in 0 until gridW) {
                val x0 = gxIdx * cellSize
                val xEnd = (x0 + cellSize - 2).coerceAtMost(width - 3)
                var gxSum = 0L
                var gySum = 0L
                var y = y0
                while (y <= yEnd) {
                    val rowOff = y * width
                    val nextRowOff = (y + 2) * width
                    var x = x0
                    while (x <= xEnd) {
                        val p = luma[rowOff + x].toInt() and 0xFF
                        val px = luma[rowOff + x + 2].toInt() and 0xFF
                        val py = luma[nextRowOff + x].toInt() and 0xFF
                        gxSum += kotlin.math.abs(px - p)
                        gySum += kotlin.math.abs(py - p)
                        x += 2
                    }
                    y += 2
                }
                rawScores[gyIdx * gridW + gxIdx] = minOf(gxSum, gySum)
            }
        }

        // 3x3 box smooth so a compact 2D matrix (~2-4 cells wide) peaks at its exact center
        val smooth = LongArray(gridW * gridH)
        for (r in 1 until gridH - 1) {
            for (c in 1 until gridW - 1) {
                var sum = 0L
                for (dr in -1..1) {
                    val rowOff = (r + dr) * gridW
                    sum += rawScores[rowOff + c - 1] + rawScores[rowOff + c] + rawScores[rowOff + c + 1]
                }
                smooth[r * gridW + c] = sum
            }
        }

        // Greedy non-maximum suppression to collect top distinct candidate centers
        val suppressed = BooleanArray(gridW * gridH)
        val centers = mutableListOf<Pair<Int, Int>>()
        val nmsRadius = 2
        repeat(maxPeaks) {
            var bestIdx = -1
            var bestScore = 0L
            for (i in smooth.indices) {
                if (!suppressed[i] && smooth[i] > bestScore) {
                    bestScore = smooth[i]
                    bestIdx = i
                }
            }
            if (bestIdx < 0 || bestScore <= 0L) return centers
            val br = bestIdx / gridW
            val bc = bestIdx % gridW
            centers.add(
                (bc * cellSize + cellSize / 2) to (br * cellSize + cellSize / 2)
            )
            for (dr in -nmsRadius..nmsRadius) {
                val nr = br + dr
                if (nr !in 0 until gridH) continue
                for (dc in -nmsRadius..nmsRadius) {
                    val nc = bc + dc
                    if (nc in 0 until gridW) {
                        suppressed[nr * gridW + nc] = true
                    }
                }
            }
        }
        return centers
    }

    private fun decodeDataMatrixOnly(yPlane: ByteArray, w: Int, h: Int): String? {
        if (w < 24 || h < 24) return null
        val source = PlanarYUVLuminanceSource(yPlane, w, h, 0, 0, w, h, false)
        return tryDataMatrix(BinaryBitmap(HybridBinarizer(source)))
            ?: tryDataMatrix(BinaryBitmap(GlobalHistogramBinarizer(source)))
    }

    private fun tryDataMatrix(bitmap: BinaryBitmap): String? {
        return try {
            dataMatrixReader.decode(bitmap, dataMatrixHints).text
        } catch (_: NotFoundException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            dataMatrixReader.reset()
        }
    }

    private fun extractRegionYPlane(
        fullPixels: IntArray,
        fullW: Int,
        fullH: Int,
        region: Region,
        contrastStretch: Boolean
    ): Triple<ByteArray, Int, Int> {
        val x = (fullW * region.xFrac).toInt().coerceIn(0, fullW - 1)
        val y = (fullH * region.yFrac).toInt().coerceIn(0, fullH - 1)
        val w = (fullW * region.wFrac).toInt().coerceIn(1, fullW - x)
        val h = (fullH * region.hFrac).toInt().coerceIn(1, fullH - y)
        val yPlane = extractRegionLuminance(fullPixels, fullW, x, y, w, h, contrastStretch)
        return Triple(yPlane, w, h)
    }

    private fun ensureSoftwareArgb8888(bitmap: Bitmap): Bitmap {
        val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        return if (isHardware || bitmap.config != Bitmap.Config.ARGB_8888) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        } else {
            bitmap
        }
    }

    private fun downscaleIfNeeded(bitmap: Bitmap, maxSide: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longest = maxOf(w, h)
        if (longest <= maxSide || w <= 0 || h <= 0) return bitmap
        val scale = maxSide.toFloat() / longest.toFloat()
        val targetW = (w * scale).toInt().coerceAtLeast(1)
        val targetH = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun extractRegionLuminance(
        fullPixels: IntArray,
        stride: Int,
        startX: Int,
        startY: Int,
        width: Int,
        height: Int,
        contrastStretch: Boolean
    ): ByteArray {
        val yPlane = ByteArray(width * height)
        var outIdx = 0
        var minLuma = 255
        var maxLuma = 0

        for (row in 0 until height) {
            val rowOffset = (startY + row) * stride + startX
            for (col in 0 until width) {
                val rgb = fullPixels[rowOffset + col]
                val r = (rgb shr 16) and 0xFF
                val g = (rgb shr 8) and 0xFF
                val b = rgb and 0xFF
                val luma = ((77 * r + 150 * g + 29 * b) shr 8).coerceIn(0, 255)
                yPlane[outIdx++] = luma.toByte()
                if (luma < minLuma) minLuma = luma
                if (luma > maxLuma) maxLuma = luma
            }
        }

        if (contrastStretch && maxLuma - minLuma in 10..220) {
            val range = maxLuma - minLuma
            for (i in yPlane.indices) {
                val v = yPlane[i].toInt() and 0xFF
                val stretched = ((v - minLuma) * 255) / range
                yPlane[i] = stretched.coerceIn(0, 255).toByte()
            }
        }

        return yPlane
    }

    private data class Region(
        val xFrac: Double,
        val yFrac: Double,
        val wFrac: Double,
        val hFrac: Double
    )

    companion object {
        private const val MAX_DECODE_SIDE_PX = 2400
        private const val FALLBACK_SCALE_SIDE_PX = 1200
    }
}
