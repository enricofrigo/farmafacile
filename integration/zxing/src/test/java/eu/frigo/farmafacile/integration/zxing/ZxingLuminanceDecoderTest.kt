package eu.frigo.farmafacile.integration.zxing

import com.google.zxing.BarcodeFormat
import com.google.zxing.common.BitMatrix
import com.google.zxing.datamatrix.DataMatrixWriter
import com.google.zxing.oned.Code39Writer
import com.google.zxing.oned.EAN13Writer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZxingLuminanceDecoderTest {

    private val decoder = ZxingLuminanceDecoder()

    @Test
    fun `decodes GS1 DataMatrix round-trip from luminance plane`() {
        val payload = "01080123456789011727123110LOT123"
        val matrix = DataMatrixWriter().encode(payload, BarcodeFormat.DATA_MATRIX, 160, 160)
        val (yPlane, width, height) = matrixToQuietZoneLuminance(matrix, quietZone = 24)

        val decoded = decoder.decode(yPlane, width, height, rotationDegrees = 0)
        assertEquals(payload, decoded)
    }

    @Test
    fun `decodes EAN-13 barcode at 0 and 90 degrees rotation`() {
        val ean13 = "8012345678907"
        val matrix = EAN13Writer().encode(ean13, BarcodeFormat.EAN_13, 240, 100)
        val (yPlane, width, height) = matrixToQuietZoneLuminance(matrix, quietZone = 24)

        assertEquals(ean13, decoder.decode(yPlane, width, height, rotationDegrees = 0))

        // Rotate image 270 degrees to simulate a 90-degree camera sensor orientation
        val rotatedInput = ByteArray(width * height)
        var i = 0
        for (x in width - 1 downTo 0) {
            for (y in 0 until height) {
                rotatedInput[i++] = yPlane[y * width + x]
            }
        }
        assertEquals(ean13, decoder.decode(rotatedInput, height, width, rotationDegrees = 90))
    }

    @Test
    fun `decodes Italian optical stamp Code 39 (Code 32) centered in ROI`() {
        val code32 = "0D4YB4"
        val matrix = Code39Writer().encode(code32, BarcodeFormat.CODE_39, 260, 100)
        // Larger quiet zone simulates a barcode centered inside a camera frame (tested via central ROI pass)
        val (yPlane, width, height) = matrixToQuietZoneLuminance(matrix, quietZone = 60)

        assertEquals(code32, decoder.decode(yPlane, width, height, rotationDegrees = 0))
    }

    @Test
    fun `decodeAll extracts BOTH Code 39 (Code 32) and GS1 DataMatrix from the same frame`() {
        val code32 = "0D4YB4"
        val gs1Payload = "01080123456789011727123110LOT123"
        val code39Matrix = Code39Writer().encode(code32, BarcodeFormat.CODE_39, 260, 80)
        val dmMatrix = DataMatrixWriter().encode(gs1Payload, BarcodeFormat.DATA_MATRIX, 140, 140)

        val quiet = 40
        val gap = 40
        val canvasW = maxOf(code39Matrix.width, dmMatrix.width) + quiet * 2
        val canvasH = code39Matrix.height + gap + dmMatrix.height + quiet * 2
        val yPlane = ByteArray(canvasW * canvasH) { 0xFF.toByte() }

        // Place Code 39 in top half
        val c39Left = (canvasW - code39Matrix.width) / 2
        for (y in 0 until code39Matrix.height) {
            for (x in 0 until code39Matrix.width) {
                if (code39Matrix.get(x, y)) {
                    yPlane[(quiet + y) * canvasW + (c39Left + x)] = 0x00.toByte()
                }
            }
        }
        // Place DataMatrix in bottom half
        val dmLeft = (canvasW - dmMatrix.width) / 2
        val dmTop = quiet + code39Matrix.height + gap
        for (y in 0 until dmMatrix.height) {
            for (x in 0 until dmMatrix.width) {
                if (dmMatrix.get(x, y)) {
                    yPlane[(dmTop + y) * canvasW + (dmLeft + x)] = 0x00.toByte()
                }
            }
        }

        val results = decoder.decodeAll(yPlane, canvasW, canvasH, rotationDegrees = 0)
        assertTrue("Expected Code 32 $code32 in $results", code32 in results)
        assertTrue("Expected GS1 DataMatrix $gs1Payload in $results", gs1Payload in results)
    }

    private fun matrixToQuietZoneLuminance(
        matrix: BitMatrix,
        quietZone: Int
    ): Triple<ByteArray, Int, Int> {
        val width = matrix.width + quietZone * 2
        val height = matrix.height + quietZone * 2
        val yPlane = ByteArray(width * height) { 0xFF.toByte() } // white background

        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix.get(x, y)) {
                    yPlane[(y + quietZone) * width + (x + quietZone)] = 0x00.toByte() // black module
                }
            }
        }
        return Triple(yPlane, width, height)
    }
}
