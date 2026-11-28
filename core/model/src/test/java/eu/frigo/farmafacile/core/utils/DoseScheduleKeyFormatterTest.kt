package eu.frigo.farmafacile.core.utils

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class DoseScheduleKeyFormatterTest {

    @Test
    fun `format LocalDateTime truncates seconds and uses ISO T separator`() {
        val dt = LocalDateTime.of(2026, 11, 27, 8, 5, 42)
        assertEquals("2026-11-27T08:05", DoseScheduleKeyFormatter.format(dt))
    }

    @Test
    fun `format LocalDate and time string produces canonical ISO key`() {
        val date = LocalDate.of(2026, 11, 27)
        assertEquals("2026-11-27T08:00", DoseScheduleKeyFormatter.format(date, "08:00"))
        assertEquals("2026-11-27T20:30", DoseScheduleKeyFormatter.format(date, LocalTime.of(20, 30)))
    }

    @Test
    fun `normalize converts legacy space format and seconds to canonical ISO key`() {
        assertEquals("2026-11-27T08:00", DoseScheduleKeyFormatter.normalize("2026-11-27 08:00"))
        assertEquals("2026-11-27T08:00", DoseScheduleKeyFormatter.normalize("2026-11-27T08:00:00"))
        assertEquals("2026-11-27T08:00", DoseScheduleKeyFormatter.normalize("2026-11-27T08:00"))
    }
}
