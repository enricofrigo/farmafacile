package eu.frigo.farmafacile.core.barcode

import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BarcodeFusionMergerTest {

    private val classifier = PharmaBarcodeClassifier(Gs1DataMatrixParser())

    @Test
    fun `fuses 2 DataMatrix and 2 linear barcodes from an Italian stamp plus GS1 box into one complete record`() {
        val rawBatch = listOf(
            "https://promo.example.com/buscopan", // Promotional QR (Unknown -> ignored)
            "0003531594",                          // ITF-10 serial (IgnoredOpticalStampSerial -> ignored)
            "19XMP8",                              // Code 39 (AIC only)
            "000353159419XMP8",                    // IPZS rectangular DataMatrix (AIC + targa 000353159)
            "01080324720297241728053110LOT42"      // GS1 DataMatrix (GTIN + expiry + lot)
        )

        val merged = BarcodeFusionMerger.merge(rawBatch, classifier)
        assertNotNull(merged)
        merged!!

        assertTrue(merged.hasStructuredCode)
        assertTrue(merged.isCompleteForFastFinalize)
        assertTrue(merged.isCode32Scan)
        assertNull(merged.rawUnknownFallback)
        assertEquals("043962024", merged.data.aic)
        assertEquals("08032472029724", merged.data.gtin)
        assertEquals(LocalDate.of(2028, 5, 31), merged.data.expirationDate)
        assertEquals("LOT42", merged.data.lotNumber)
        assertEquals("000353159", merged.data.serialNumber)
    }

    @Test
    fun `prefers GS1 AI 716 and AI 21 over IPZS Code 32 and targa when both exist`() {
        val merged = BarcodeFusionMerger.merge(
            listOf(
                "000353159419XMP8",
                "01080123456789011728123110L1\u001D21GS1SER99\u001D716043962024"
            ),
            classifier
        )!!

        assertTrue(merged.isCompleteForFastFinalize)
        assertEquals("043962024", merged.data.aic)
        assertEquals("GS1SER99", merged.data.serialNumber)
        assertEquals(LocalDate.of(2028, 12, 31), merged.data.expirationDate)
    }

    @Test
    fun `combines EAN-13 with Code 32 when no GS1 DataMatrix is present`() {
        val merged = BarcodeFusionMerger.merge(
            listOf("8012345678907", "08LL68"),
            classifier
        )!!

        assertTrue(merged.hasStructuredCode)
        assertFalse(merged.isCompleteForFastFinalize)
        assertTrue(merged.isCode32Scan)
        assertEquals("008997064", merged.data.aic)
        assertEquals("8012345678907", merged.data.gtin)
        assertNull(merged.data.expirationDate)
    }

    @Test
    fun `returns null when batch contains only blanks or optical stamp serials`() {
        assertNull(BarcodeFusionMerger.merge(listOf("", "   ", "0003531594", "123456789"), classifier))
    }

    @Test
    fun `falls back to Unknown only when no structured pharmaceutical barcode is present`() {
        val merged = BarcodeFusionMerger.merge(listOf("0003531594", "CUSTOM-REF-99"), classifier)!!
        assertFalse(merged.hasStructuredCode)
        assertFalse(merged.isCompleteForFastFinalize)
        assertEquals("CUSTOM-REF-99", merged.rawUnknownFallback)
        assertEquals("CUSTOM-REF-99", merged.data.rawContent)
    }
}
