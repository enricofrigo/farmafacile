package eu.frigo.farmafacile.core.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class EffectiveExpiryCalculatorTest {

    private val today = LocalDate.of(2026, 12, 20)

    @Test
    fun `uses PAO date when openedDate + paoDays is earlier than package expiry`() {
        val result = EffectiveExpiryCalculator.calculate(
            packageExpiryDate = LocalDate.of(2028, 6, 30),
            openedDate = LocalDate.of(2026, 12, 10),
            paoDays = 30,
            referenceDate = today
        )

        assertEquals(LocalDate.of(2027, 1, 9), result.effectiveExpiryDate)
        assertTrue(result.isPaoDriven)
        assertEquals(ExpiryUrgencyLevel.CRITICAL, result.status.level)
        assertEquals(20L, result.status.daysRemaining)
    }

    @Test
    fun `uses package expiry when package expires before PAO`() {
        val result = EffectiveExpiryCalculator.calculate(
            packageExpiryDate = LocalDate.of(2026, 12, 25),
            openedDate = LocalDate.of(2026, 12, 20),
            paoDays = 30,
            referenceDate = today
        )

        assertEquals(LocalDate.of(2026, 12, 25), result.effectiveExpiryDate)
        assertFalse(result.isPaoDriven)
        assertEquals(ExpiryUrgencyLevel.CRITICAL, result.status.level)
        assertEquals(5L, result.status.daysRemaining)
    }

    @Test
    fun `handles PAO only, package only, and missing dates`() {
        val paoOnly = EffectiveExpiryCalculator.calculate(
            packageExpiryDate = null,
            openedDate = LocalDate.of(2026, 11, 1),
            paoDays = 30,
            referenceDate = today
        )
        assertEquals(LocalDate.of(2026, 12, 1), paoOnly.effectiveExpiryDate)
        assertTrue(paoOnly.isPaoDriven)
        assertEquals(ExpiryUrgencyLevel.EXPIRED, paoOnly.status.level)

        val none = EffectiveExpiryCalculator.calculate(null, null, null, referenceDate = today)
        assertNull(none.effectiveExpiryDate)
        assertFalse(none.isPaoDriven)
        assertEquals(ExpiryUrgencyLevel.UNKNOWN, none.status.level)
    }

    @Test
    fun `ignores PAO date when recalculateOnOpen is false`() {
        val result = EffectiveExpiryCalculator.calculate(
            packageExpiryDate = LocalDate.of(2028, 6, 30),
            openedDate = LocalDate.of(2026, 12, 10),
            paoDays = 30,
            referenceDate = today,
            recalculateOnOpen = false
        )

        assertEquals(LocalDate.of(2028, 6, 30), result.effectiveExpiryDate)
        assertEquals(LocalDate.of(2027, 1, 9), result.paoExpiryDate)
        assertFalse(result.isPaoDriven)
        assertEquals(ExpiryUrgencyLevel.GOOD, result.status.level)
    }
}
