package eu.frigo.farmafacile.core.utils

import eu.frigo.farmafacile.domain.model.DosageSchedule
import eu.frigo.farmafacile.domain.model.DosageScheduleMode
import eu.frigo.farmafacile.domain.model.IntervalAnchorMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

data class ScheduledDoseSlot(
    val slotKey: String,
    val triggerAt: ZonedDateTime,
    val scheduledTimeIso: String
)

/**
 * Pure JVM, DST-safe calculator for therapy reminder occurrences and daily dose lists.
 *
 * Supports:
 * - [DosageScheduleMode.TIMES_PER_DAY]: explicit HH:mm slots with day-of-week bitmask and date range.
 * - [DosageScheduleMode.EVERY_N_HOURS]: fixed interval or dynamic from last actual intake.
 */
object DosageScheduleCalculator {

    private const val MAX_LOOKAHEAD_DAYS = 14L
    private const val MAX_INTERVAL_STEPS = 500

    /**
     * Computes the next alarm slot(s) strictly after [now] for [schedule].
     */
    fun computeNextOccurrences(
        schedule: DosageSchedule,
        now: ZonedDateTime,
        lastTakenAt: Instant? = null
    ): List<ScheduledDoseSlot> {
        if (!schedule.isActive) return emptyList()

        val startDate = schedule.parsedStartDate()
        val endDate = schedule.parsedEndDate()
        val today = now.toLocalDate()
        if (endDate != null && today.isAfter(endDate)) return emptyList()

        return when (schedule.effectiveMode) {
            DosageScheduleMode.TIMES_PER_DAY -> computeNextTimesPerDay(schedule, now, startDate, endDate)
            DosageScheduleMode.EVERY_N_HOURS -> computeNextEveryNHours(schedule, now, lastTakenAt, startDate, endDate)
        }
    }

    /**
     * Computes the list of dose times scheduled on [date] (in [zone]) for display in DosageScreen.
     */
    fun computeDosesForDate(
        schedule: DosageSchedule,
        date: LocalDate,
        zone: ZoneId,
        lastTakenAt: Instant? = null
    ): List<LocalDateTime> {
        if (!schedule.isActive) return emptyList()
        val startDate = schedule.parsedStartDate()
        val endDate = schedule.parsedEndDate()
        if (startDate != null && date.isBefore(startDate)) return emptyList()
        if (endDate != null && date.isAfter(endDate)) return emptyList()
        if (!schedule.isDayEnabled(date)) return emptyList()

        return when (schedule.effectiveMode) {
            DosageScheduleMode.TIMES_PER_DAY -> {
                schedule.times
                    .mapNotNull { runCatching { LocalTime.parse(it) }.getOrNull() }
                    .distinct()
                    .sorted()
                    .map { date.atTime(it) }
            }

            DosageScheduleMode.EVERY_N_HOURS -> {
                val interval = schedule.intervalHours?.takeIf { it > 0 } ?: return emptyList()
                val dayStart = date.atStartOfDay(zone)
                val dayEnd = date.plusDays(1).atStartOfDay(zone)

                val anchor: ZonedDateTime = if (
                    schedule.effectiveIntervalAnchorMode == IntervalAnchorMode.FROM_LAST_INTAKE &&
                    lastTakenAt != null
                ) {
                    lastTakenAt.atZone(zone).plusHours(interval.toLong())
                } else {
                    resolveFixedAnchor(schedule, dayStart)
                }

                // Move anchor to the first occurrence >= dayStart
                var cursor = anchor
                var guard = 0
                while (cursor.isBefore(dayStart) && guard < MAX_INTERVAL_STEPS) {
                    cursor = cursor.plusHours(interval.toLong())
                    guard++
                }
                while (!cursor.minusHours(interval.toLong()).isBefore(dayStart) && guard < MAX_INTERVAL_STEPS) {
                    cursor = cursor.minusHours(interval.toLong())
                    guard++
                }

                val results = mutableListOf<LocalDateTime>()
                while (cursor.isBefore(dayEnd) && results.size < 48) {
                    if (!cursor.isBefore(dayStart)) {
                        results.add(cursor.toLocalDateTime())
                    }
                    cursor = cursor.plusHours(interval.toLong())
                }
                results
            }
        }
    }

    private fun computeNextTimesPerDay(
        schedule: DosageSchedule,
        now: ZonedDateTime,
        startDate: LocalDate?,
        endDate: LocalDate?
    ): List<ScheduledDoseSlot> {
        if (schedule.times.isEmpty()) return emptyList()
        val zone = now.zone
        val earliestDate = maxOfDate(now.toLocalDate(), startDate)
        val slots = mutableListOf<ScheduledDoseSlot>()

        for (timeStr in schedule.times.distinct()) {
            val localTime = runCatching { LocalTime.parse(timeStr) }.getOrNull() ?: continue
            var candidateDate = earliestDate
            var found: ZonedDateTime? = null

            for (offset in 0L..MAX_LOOKAHEAD_DAYS) {
                val date = candidateDate.plusDays(offset)
                if (endDate != null && date.isAfter(endDate)) break
                if (!schedule.isDayEnabled(date)) continue

                val candidate = date.atTime(localTime).atZone(zone)
                if (candidate.isAfter(now)) {
                    found = candidate
                    break
                }
            }

            if (found != null) {
                slots.add(
                    ScheduledDoseSlot(
                        slotKey = timeStr,
                        triggerAt = found,
                        scheduledTimeIso = DoseScheduleKeyFormatter.format(found.toLocalDateTime())
                    )
                )
            }
        }
        return slots
    }

    private fun computeNextEveryNHours(
        schedule: DosageSchedule,
        now: ZonedDateTime,
        lastTakenAt: Instant?,
        startDate: LocalDate?,
        endDate: LocalDate?
    ): List<ScheduledDoseSlot> {
        val interval = schedule.intervalHours?.takeIf { it > 0 } ?: return emptyList()
        val zone = now.zone
        val stepHours = interval.toLong()

        var candidate: ZonedDateTime = if (
            schedule.effectiveIntervalAnchorMode == IntervalAnchorMode.FROM_LAST_INTAKE &&
            lastTakenAt != null
        ) {
            lastTakenAt.atZone(zone).plusHours(stepHours)
        } else {
            resolveFixedAnchor(schedule, now)
        }

        // Advance in fixed interval steps until strictly after now, >= startDate, and on an enabled weekday
        var steps = 0
        while (steps < MAX_INTERVAL_STEPS) {
            val date = candidate.toLocalDate()
            if (endDate != null && date.isAfter(endDate)) return emptyList()

            val afterNow = candidate.isAfter(now)
            val afterStart = startDate == null || !date.isBefore(startDate)
            val dayAllowed = schedule.isDayEnabled(date)

            if (afterNow && afterStart && dayAllowed) {
                return listOf(
                    ScheduledDoseSlot(
                        slotKey = "interval_${interval}h",
                        triggerAt = candidate,
                        scheduledTimeIso = DoseScheduleKeyFormatter.format(candidate.toLocalDateTime())
                    )
                )
            }
            candidate = candidate.plusHours(stepHours)
            steps++
        }
        return emptyList()
    }

    private fun resolveFixedAnchor(schedule: DosageSchedule, reference: ZonedDateTime): ZonedDateTime {
        val zone = reference.zone
        schedule.anchorStartEpochMillis?.let { anchorMs ->
            return Instant.ofEpochMilli(anchorMs).atZone(zone)
        }
        val firstTime = schedule.times.firstOrNull()?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            ?: LocalTime.of(8, 0)
        val baseDate = schedule.parsedStartDate() ?: reference.toLocalDate()
        return baseDate.atTime(firstTime).atZone(zone)
    }

    private fun DosageSchedule.isDayEnabled(date: LocalDate): Boolean = isDayEnabled(date.dayOfWeek)

    private fun maxOfDate(a: LocalDate, b: LocalDate?): LocalDate =
        if (b != null && b.isAfter(a)) b else a
}
