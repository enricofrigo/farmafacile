package eu.frigo.farmafacile.core.gs1

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

class Gs1DataMatrixParserTest {

    private lateinit var parser: Gs1DataMatrixParser

    @Before
    fun setUp() {
        parser = Gs1DataMatrixParser()
    }

    @Test
    fun testStandardGs1BarcodeWithGsSeparator() {
        // AI 01 (GTIN), AI 17 (Expiry 31/12/2026), AI 10 (Lot LOT12345), AI 21 (Serial SER987), AI 716 (AIC 000367045)
        val raw = "01080123456789011726123110LOT12345\u001D21SER987\u001D716000367045"
        val result = parser.parse(raw)

        assertEquals("08012345678901", result.gtin)
        assertEquals(LocalDate.of(2026, 12, 31), result.expirationDate)
        assertEquals("LOT12345", result.lotNumber)
        assertEquals("SER987", result.serialNumber)
        assertEquals("000367045", result.aic)
        assertTrue(result.hasAic)
    }

    @Test
    fun testMedicalDeviceDataMatrixWithAi240ManufacturerCode() {
        // Medical Device DataMatrix carrying AI 01, AI 17, AI 10, AI 240 (Manufacturer Code / REF PD01R)
        val raw = "01080012345678901728063010LOT999\u001D240PD01R"
        val result = parser.parse(raw)

        assertEquals("08001234567890", result.gtin)
        assertEquals(LocalDate.of(2028, 6, 30), result.expirationDate)
        assertEquals("LOT999", result.lotNumber)
        assertEquals("PD01R", result.manufacturerCode)
        assertNull(result.aic)
        assertFalse(result.hasAic)
    }

    @Test
    fun testBracketedMedicalDeviceWithAi240() {
        val raw = "(01)08001234567890(17)270531(10)LOTABC(240)ACDM-01-07(21)SN12345"
        val result = parser.parse(raw)

        assertEquals("08001234567890", result.gtin)
        assertEquals(LocalDate.of(2027, 5, 31), result.expirationDate)
        assertEquals("LOTABC", result.lotNumber)
        assertEquals("ACDM-01-07", result.manufacturerCode)
        assertEquals("SN12345", result.serialNumber)
        assertNull(result.aic)
    }

    @Test
    fun testPermutedAiOrderWithAi716First() {
        val raw = "71600059001217270630010800000000000010LOT999"
        val result = parser.parse(raw)

        assertEquals("000590012", result.aic)
        assertEquals(LocalDate.of(2027, 6, 30), result.expirationDate)
        assertEquals("08000000000000", result.gtin)
        assertEquals("LOT999", result.lotNumber)
        assertTrue(result.hasAic)
    }

    @Test
    fun testExpiryDateWithZeroDayEndOfMonth() {
        // YYMM00: 28 02 00 -> 2028 is a leap year -> Feb 29
        val parsedLeapFeb = parser.parseGs1Date("280200")
        assertEquals(LocalDate.of(2028, 2, 29), parsedLeapFeb)

        // 27 02 00 -> 2027 not leap year -> Feb 28
        val parsedNonLeapFeb = parser.parseGs1Date("270200")
        assertEquals(LocalDate.of(2027, 2, 28), parsedNonLeapFeb)

        // 26 04 00 -> April 30
        val parsedApril = parser.parseGs1Date("260400")
        assertEquals(LocalDate.of(2026, 4, 30), parsedApril)
    }

    @Test
    fun testSymbologyPrefixStripping() {
        val raw = "]d2010801234567890117261231716000367045"
        val result = parser.parse(raw)

        assertEquals("08012345678901", result.gtin)
        assertEquals("000367045", result.aic)
        assertEquals(LocalDate.of(2026, 12, 31), result.expirationDate)
    }

    @Test
    fun testMissingAicReturnsNull() {
        val raw = "01080123456789011726123110LOT123"
        val result = parser.parse(raw)

        assertNull(result.aic)
        assertFalse(result.hasAic)
        assertEquals("LOT123", result.lotNumber)
    }

    @Test
    fun testEmptyAndBlankInputs() {
        val emptyResult = parser.parse("")
        assertNull(emptyResult.aic)
        assertNull(emptyResult.expirationDate)
        assertFalse(emptyResult.hasAic)

        val nullResult = parser.parse(null)
        assertNull(nullResult.aic)
    }

    @Test
    fun testAuxiliaryFixedAi11ProductionDateDoesNotCorruptLotOrExpiry() {
        // AI 01 (GTIN) + AI 11 (Production Date 260110, ends in "10"!) + AI 17 (Expiry 280531) + AI 10 (Lot REAL_LOT)
        val raw = "0108012345678901112601101728053110REAL_LOT"
        val result = parser.parse(raw)

        assertEquals("08012345678901", result.gtin)
        assertEquals(LocalDate.of(2028, 5, 31), result.expirationDate)
        assertEquals("REAL_LOT", result.lotNumber)
    }

    @Test
    fun testAuxiliaryVariableAi30AndAi91SkippedCleanlyWithGs() {
        // AI 01 + AI 30 (count = 10) + GS + AI 91 (internal = 17250101) + GS + AI 17 (expiry) + AI 10 (lot)
        val raw = "01080012345678903010\u001D9117250101\u001D1729123110LOT77"
        val result = parser.parse(raw)

        assertEquals("08001234567890", result.gtin)
        assertEquals(LocalDate.of(2029, 12, 31), result.expirationDate)
        assertEquals("LOT77", result.lotNumber)
    }

    @Test
    fun testExtractItalianAicCandidatesFromGtin() {
        // Standard Italian pharma GTIN-14: 0 + 800 + 00367045? Wait: 0800 + 9-digit AIC + check
        val candidates = Gs1DataMatrixParser.extractItalianAicCandidatesFromGtin("08000003670452")
        assertTrue(candidates.contains("000367045"))

        // Non-Italian GTIN (prefix 40) returns empty
        assertTrue(Gs1DataMatrixParser.extractItalianAicCandidatesFromGtin("04012345678901").isEmpty())
    }

    @Test
    fun testRejectsNonNumericAi01AndAi716Values() {
        // Dulcolax IPZS optical stamp DataMatrix starts with "01" followed by alphanumeric Code 32 ("08LL68")
        val ipzsLike = parser.parse("010730820708LL68")
        assertNull(ipzsLike.gtin)
        assertFalse(ipzsLike.hasStructuredData)

        // Bracketed non-numeric AI 01 and AI 716 must also be rejected
        val invalidBracketed = parser.parse("(01)0730820708LL68(716)008997ABC")
        assertNull(invalidBracketed.gtin)
        assertNull(invalidBracketed.aic)
    }
}
