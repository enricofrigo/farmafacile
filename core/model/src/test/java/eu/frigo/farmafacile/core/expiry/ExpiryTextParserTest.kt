package eu.frigo.farmafacile.core.expiry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExpiryTextParserTest {

    private val parser = ExpiryTextParser()
    private val refDate = LocalDate.of(2026, 12, 27)

    @Test
    fun `parses Italian SCAD MM slash YYYY`() {
        val result = parser.parse("LOT 25G2444\nSCAD 05/2028", refDate)
        assertNotNull(result)
        assertEquals(LocalDate.of(2028, 5, 31), result!!.expiryDate)
        assertEquals(ExpiryParseConfidence.HIGH, result.confidence)
        assertTrue(result.isMonthYearOnly)
    }

    @Test
    fun `parses Italian SCAD dot YYYY slash MM`() {
        val result = parser.parse("SCAD. 2029/02", refDate)
        assertNotNull(result)
        assertEquals(LocalDate.of(2029, 2, 28), result!!.expiryDate)
        assertEquals(ExpiryParseConfidence.HIGH, result.confidence)
    }

    @Test
    fun `parses embossed SCAD with space separator and 2-digit year`() {
        val result = parser.parse("L. 123456\nSCAD 08 27", refDate)
        assertNotNull(result)
        assertEquals(LocalDate.of(2027, 8, 31), result!!.expiryDate)
        assertEquals(ExpiryParseConfidence.HIGH, result.confidence)
    }

    @Test
    fun `parses embossed SCAD with YY slash MM order`() {
        val result = parser.parse("SCAD: 28/03", refDate)
        assertNotNull(result)
        assertEquals(LocalDate.of(2028, 3, 31), result!!.expiryDate)
        assertEquals(ExpiryParseConfidence.HIGH, result.confidence)
    }

    @Test
    fun `parses SCAD on previous line and date on next line`() {
        val result = parser.parse("LOTTO\n25A998\nSCAD.\n11/2027", refDate)
        assertNotNull(result)
        assertEquals(LocalDate.of(2027, 11, 30), result!!.expiryDate)
        assertEquals(ExpiryParseConfidence.HIGH, result.confidence)
    }

    @Test
    fun `parses EXP and CAD international prefixes`() {
        val exp = parser.parse("EXP: 2028-10", refDate)
        assertNotNull(exp)
        assertEquals(LocalDate.of(2028, 10, 31), exp!!.expiryDate)

        val cad = parser.parse("CAD. 04.2029", refDate)
        assertNotNull(cad)
        assertEquals(LocalDate.of(2029, 4, 30), cad!!.expiryDate)
    }

    @Test
    fun `parses full day month year date`() {
        val result = parser.parse("SCAD 15/06/2028", refDate)
        assertNotNull(result)
        assertEquals(LocalDate.of(2028, 6, 15), result!!.expiryDate)
        assertFalse(result.isMonthYearOnly)
    }

    @Test
    fun `parses ISO YYYY-MM-DD date`() {
        val result = parser.parse("EXP 2028-01-22", refDate)
        assertNotNull(result)
        assertEquals(LocalDate.of(2028, 1, 22), result!!.expiryDate)
        assertFalse(result.isMonthYearOnly)
    }

    @Test
    fun `parses textual Italian and English month names`() {
        val itMonth = parser.parse("SCAD MAG 2028", refDate)
        assertNotNull(itMonth)
        assertEquals(LocalDate.of(2028, 5, 31), itMonth!!.expiryDate)

        val enMonth = parser.parse("EXP OCT 29", refDate)
        assertNotNull(enMonth)
        assertEquals(LocalDate.of(2029, 10, 31), enMonth!!.expiryDate)
    }

    @Test
    fun `recovers common embossed OCR character confusions`() {
        val result = parser.parse("5CAD O5/2O2B", refDate)
        assertNotNull(result)
        assertEquals(LocalDate.of(2028, 5, 31), result!!.expiryDate)
        assertEquals(ExpiryParseConfidence.HIGH, result.confidence)
    }

    @Test
    fun `parses compact digits only when anchored to expiry keyword`() {
        val labelled6 = parser.parse("SCAD 052028", refDate)
        assertNotNull(labelled6)
        assertEquals(LocalDate.of(2028, 5, 31), labelled6!!.expiryDate)

        val labelled6Ym = parser.parse("SCAD 202805", refDate)
        assertNotNull(labelled6Ym)
        assertEquals(LocalDate.of(2028, 5, 31), labelled6Ym!!.expiryDate)

        val labelled4 = parser.parse("SCAD 0927", refDate)
        assertNotNull(labelled4)
        assertEquals(LocalDate.of(2027, 9, 30), labelled4!!.expiryDate)

        // Without expiry keyword, compact 6 digits (like lot/AIC) must NOT be treated as a date
        assertNull(parser.parse("052028", refDate))
    }

    @Test
    fun `ignores lot and manufacturing date lines and prefers expiry date`() {
        val boxText = """
            LOT 05/2025
            MFG 01/2025
            SCAD 01/2028
        """.trimIndent()
        val result = parser.parse(boxText, refDate)
        assertNotNull(result)
        assertEquals(LocalDate.of(2028, 1, 31), result!!.expiryDate)
    }

    @Test
    fun `parses unlabeled MM slash YYYY with medium confidence and prefers later date`() {
        val result = parser.parse("02/2025\n02/2028", refDate)
        assertNotNull(result)
        assertEquals(LocalDate.of(2028, 2, 29), result!!.expiryDate)
        assertEquals(ExpiryParseConfidence.MEDIUM, result.confidence)
    }

    @Test
    fun `parses date when lot follows on same line`() {
        val result = parser.parse("SCAD 07/2029 LOT 042026", refDate)
        assertNotNull(result)
        assertEquals(LocalDate.of(2029, 7, 31), result!!.expiryDate)
    }

    @Test
    fun `rejects out of range years and invalid months`() {
        assertNull(parser.parse("SCAD 13/2028", refDate))
        assertNull(parser.parse("SCAD 05/1998", refDate))
        assertNull(parser.parse("SCAD 05/2099", refDate))
        assertNull(parser.parse("AIC 012745028", refDate))
    }
}
