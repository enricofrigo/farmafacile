package eu.frigo.farmafacile.core.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbossedTextPreprocessorTest {

    @Test
    fun `enhanceEmbossedLuma amplifies subtle embossed contrast under uneven lighting`() {
        val w = 80
        val h = 40
        val data = ByteArray(w * h)
        // Simulate uneven illumination (left dark 100 -> right bright 200) with a shallow -12 embossed stroke
        for (y in 0 until h) {
            for (x in 0 until w) {
                val bg = 100 + (x * 100) / w
                val isStroke = y in 16..22 && x in 20..60
                val v = if (isStroke) bg - 12 else bg
                data[y * w + x] = v.coerceIn(0, 255).toByte()
            }
        }

        val enhanced = EmbossedTextPreprocessor.enhanceEmbossedLuma(
            EmbossedTextPreprocessor.LumaFrame(data, w, h)
        )

        val bgSample = enhanced.data[5 * w + 40].toInt() and 0xFF
        val strokeSample = enhanced.data[19 * w + 40].toInt() and 0xFF
        assertTrue(
            "Expected amplified contrast (> 60), got bg=$bgSample stroke=$strokeSample",
            bgSample - strokeSample > 60
        )
    }

    @Test
    fun `rotateAndCropCentralRoi rotates 90 degrees and crops central band`() {
        val src = EmbossedTextPreprocessor.LumaFrame(ByteArray(100 * 200), width = 100, height = 200)
        val roi = EmbossedTextPreprocessor.rotateAndCropCentralRoi(
            luma = src,
            rotationDegrees = 90,
            widthFraction = 0.8f,
            heightFraction = 0.4f
        )
        // After 90 deg rotation, frame is 200x100 -> 80% x 40% = 160x40
        assertEquals(160, roi.width)
        assertEquals(40, roi.height)
    }
}
