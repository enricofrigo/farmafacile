package eu.frigo.farmafacile.core.barcode

import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ItalianCode32DecoderTest {

    private val classifier = PharmaBarcodeClassifier(Gs1DataMatrixParser())

    @Test
    fun `decodes real Italian AIC codes from Code 32 Base-32 strings`() {
        // Tachipirina 500 20cpr: AIC 012745028 -> Base32 0D4YB4
        assertEquals("0D4YB4", ItalianCode32Decoder.encodeFromAic("012745028"))
        assertEquals("012745028", ItalianCode32Decoder.decodeToAic("0D4YB4"))
        assertEquals("012745028", ItalianCode32Decoder.decodeToAic("A0D4YB4"))
        assertEquals("012745028", ItalianCode32Decoder.decodeToAic("*0D4YB4*"))

        // Moment 200: AIC 025669021
        val momentCode32 = ItalianCode32Decoder.encodeFromAic("025669021")!!
        assertEquals("025669021", ItalianCode32Decoder.decodeToAic(momentCode32))

        // Tisana Kelemata: AIC 000367045
        val kelemataCode32 = ItalianCode32Decoder.encodeFromAic("000367045")!!
        assertEquals("000367045", ItalianCode32Decoder.decodeToAic(kelemataCode32))
    }

    @Test
    fun `rejects invalid check digit and forbidden vowels A E I O`() {
        // Check digit tampered: 012745029 instead of 012745028
        assertFalse(ItalianCode32Decoder.isValidAicCheckDigit("012745029"))
        assertTrue(ItalianCode32Decoder.isValidAicCheckDigit("012745028"))

        // Forbidden vowels inside the 6-char body
        assertNull(ItalianCode32Decoder.decodeToAic("0A4YB4"))
        assertNull(ItalianCode32Decoder.decodeToAic("0E4YB4"))
        assertNull(ItalianCode32Decoder.decodeToAic("0I4YB4"))
        assertNull(ItalianCode32Decoder.decodeToAic("0O4YB4"))

        // Wrong lengths
        assertNull(ItalianCode32Decoder.decodeToAic("0D4YB"))
        assertNull(ItalianCode32Decoder.decodeToAic("00D4YB4"))
        assertNull(ItalianCode32Decoder.decodeToAic(""))
    }

    @Test
    fun `classifier distinguishes Code 32 AIC from optical stamp numeric serial barcode`() {
        val code32Result = classifier.classify("A0D4YB4")
        assertTrue(code32Result is ClassifiedBarcode.ItalianCode32Aic)
        assertEquals("012745028", (code32Result as ClassifiedBarcode.ItalianCode32Aic).aic)

        // Second barcode on Italian optical stamp: 9-digit package serial not matching valid AIC
        val serialResult = classifier.classify("123456789")
        assertTrue(serialResult is ClassifiedBarcode.IgnoredOpticalStampSerial)
    }

    @Test
    fun `classifier recognizes GS1 DataMatrix with EU NHRN and valid EAN-13`() {
        val gs1Result = classifier.classify("]d201040123456789011728020010LOT9\u001D710PZN12345")
        assertTrue(gs1Result is ClassifiedBarcode.Gs1DataMatrix)
        val data = (gs1Result as ClassifiedBarcode.Gs1DataMatrix).data
        assertEquals("04012345678901", data.gtin)
        assertEquals("2028-02-29", data.expirationDate.toString())
        assertEquals("710", data.nhrnAi)
        assertEquals("PZN12345", data.nhrn)

        val eanResult = classifier.classify("8012345678907")
        assertTrue(eanResult is ClassifiedBarcode.EanOrMinsan)
        assertEquals("8012345678907", (eanResult as ClassifiedBarcode.EanOrMinsan).code)
    }
}
