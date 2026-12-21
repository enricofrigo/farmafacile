package eu.frigo.farmafacile.core.utils

import eu.frigo.farmafacile.domain.model.DosageSchedule
import eu.frigo.farmafacile.domain.model.DosageScheduleMode
import eu.frigo.farmafacile.domain.model.IntervalAnchorMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

class DosageScheduleCalculatorTest {

    @Test
    fun `TIMES_PER_DAY respects days of week mask and skips disabled days`() {
        // 2026-12-21 is a Monday
        val mondayMorning = ZonedDateTime.of(2026, 12, 21, 9, 0, 0, 0, ZoneOffset.UTC)
        val monWedFriMask = DosageSchedule.dayBit(DayOfWeek.MONDAY) or
            DosageSchedule.dayBit(DayOfWeek.WEDNESDAY) or
            DosageSchedule.dayBit(DayOfWeek.FRIDAY)

        val schedule = DosageSchedule(
            times = listOf("08:00", "20:00"),
            isActive = true,
            mode = DosageScheduleMode.TIMES_PER_DAY,
            daysOfWeekMask = monWedFriMask
        )

        val slots = DosageScheduleCalculator.computeNextOccurrences(schedule, mondayMorning)
        assertEquals(2, slots.size)
        // 08:00 already passed on Monday -> Tuesday disabled -> next is Wednesday 2026-12-23T08:00
        assertEquals("2026-12-23T08:00", slots.first { it.slotKey == "08:00" }.scheduledTimeIso)
        // 20:00 is still ahead on Monday -> 2026-12-21T20:00
        assertEquals("2026-12-21T20:00", slots.first { it.slotKey == "20:00" }.scheduledTimeIso)
    }

    @Test
    fun `EVERY_N_HOURS FROM_LAST_INTAKE schedules exactly N hours after last actual intake`() {
        val now = ZonedDateTime.of(2026, 12, 21, 8, 45, 0, 0, ZoneOffset.UTC)
        val lastTaken = Instant.parse("2026-12-21T08:40:00Z")
        val schedule = DosageSchedule(
            isActive = true,
            mode = DosageScheduleMode.EVERY_N_HOURS,
            intervalHours = 8,
            intervalAnchorMode = IntervalAnchorMode.FROM_LAST_INTAKE
        )

        val slots = DosageScheduleCalculator.computeNextOccurrences(schedule, now, lastTakenAt = lastTaken)
        assertEquals(1, slots.size)
        assertEquals("2026-12-21T16:40", slots.first().scheduledTimeIso)
    }

    @Test
    fun `EVERY_N_HOURS FIXED_SCHEDULE advances in fixed multiples from anchor`() {
        val anchor = Instant.parse("2026-12-21T08:00:00Z")
        val now = ZonedDateTime.of(2026, 12, 21, 17, 10, 0, 0, ZoneOffset.UTC)
        val schedule = DosageSchedule(
            isActive = true,
            mode = DosageScheduleMode.EVERY_N_HOURS,
            intervalHours = 8,
            intervalAnchorMode = IntervalAnchorMode.FIXED_SCHEDULE,
            anchorStartEpochMillis = anchor.toEpochMilli()
        )

        val slots = DosageScheduleCalculator.computeNextOccurrences(schedule, now)
        assertEquals(1, slots.size)
        // 08:00 -> 16:00 (past) -> 00:00 next day
        assertEquals("2026-12-22T00:00", slots.first().scheduledTimeIso)
    }

    @Test
    fun `returns empty when endDate has passed or schedule is inactive`() {
        val now = ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, ZoneOffset.UTC)
        val expiredSchedule = DosageSchedule(
            times = listOf("20:00"),
            isActive = true,
            endDateIso = "2026-12-20"
        )
        assertTrue(DosageScheduleCalculator.computeNextOccurrences(expiredSchedule, now).isEmpty())

        val inactive = DosageSchedule(times = listOf("20:00"), isActive = false)
        assertTrue(DosageScheduleCalculator.computeNextOccurrences(inactive, now).isEmpty())
    }

    @Test
    fun `handles Europe Rome DST spring-forward transition without shifting wall clock time`() {
        val rome = ZoneId.of("Europe/Rome")
        // 2026-03-29 is DST spring-forward in Europe/Rome (02:00 -> 03:00)
        val beforeDst = ZonedDateTime.of(2026, 3, 28, 21, 0, 0, 0, rome)
        val schedule = DosageSchedule(
            times = listOf("08:00"),
            isActive = true,
            mode = DosageScheduleMode.TIMES_PER_DAY
        )

        val slots = DosageScheduleCalculator.computeNextOccurrences(schedule, beforeDst)
        assertEquals(1, slots.size)
        assertEquals("2026-03-29T08:00", slots.first().scheduledTimeIso)
        assertEquals(8, slots.first().triggerAt.hour)
    }

    @Test
    fun `computeDosesForDate produces all EVERY_N_HOURS slots within a single day`() {
        val schedule = DosageSchedule(
            isActive = true,
            mode = DosageScheduleMode.EVERY_N_HOURS,
            intervalHours = 8,
            intervalAnchorMode = IntervalAnchorMode.FIXED_SCHEDULE,
            anchorStartEpochMillis = Instant.parse("2026-12-21T06:00:00Z").toEpochMilli()
        )
        val doses = DosageScheduleCalculator.computeDosesForDate(
            schedule = schedule,
            date = LocalDate.of(2026, 12, 21),
            zone = ZoneOffset.UTC
        )
        assertEquals(listOf("2026-12-21T06:00", "2026-12-21T14:00", "2026-12-21T22:00"), doses.map { it.toString() })
    }
}
