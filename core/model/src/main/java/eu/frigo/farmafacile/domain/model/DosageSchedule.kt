package eu.frigo.farmafacile.domain.model

import java.time.DayOfWeek
import java.time.LocalDate

enum class DosageScheduleMode {
    TIMES_PER_DAY,
    EVERY_N_HOURS
}

enum class IntervalAnchorMode {
    FIXED_SCHEDULE,
    FROM_LAST_INTAKE
}

/**
 * Defines a flexible dosage / therapy schedule for a medicine.
 *
 * Designed to stay 100% backward-compatible with legacy Gson JSON payloads where only
 * `times`, `instructions`, and `isActive` were serialized.
 */
data class DosageSchedule(
    val times: List<String> = emptyList(),
    val instructions: String? = null,
    val isActive: Boolean = true,
    val mode: DosageScheduleMode? = DosageScheduleMode.TIMES_PER_DAY,
    val intervalHours: Int? = null,
    val intervalAnchorMode: IntervalAnchorMode? = IntervalAnchorMode.FIXED_SCHEDULE,
    val anchorStartEpochMillis: Long? = null,
    val daysOfWeekMask: Int = ALL_DAYS_MASK,
    val startDateIso: String? = null,
    val endDateIso: String? = null,
    val decrementQuantityOnTake: Boolean = false,
    val personLabel: String? = null
) {
    val effectiveMode: DosageScheduleMode
        get() = mode ?: DosageScheduleMode.TIMES_PER_DAY

    val effectiveIntervalAnchorMode: IntervalAnchorMode
        get() = intervalAnchorMode ?: IntervalAnchorMode.FIXED_SCHEDULE

    val effectiveDaysOfWeekMask: Int
        get() = if (daysOfWeekMask and ALL_DAYS_MASK == 0) ALL_DAYS_MASK else (daysOfWeekMask and ALL_DAYS_MASK)

    fun parsedStartDate(): LocalDate? = startDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun parsedEndDate(): LocalDate? = endDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun isDayEnabled(dayOfWeek: DayOfWeek): Boolean {
        val bit = 1 shl (dayOfWeek.value - 1)
        return (effectiveDaysOfWeekMask and bit) != 0
    }

    companion object {
        const val ALL_DAYS_MASK: Int = 0b1111111 // 127 (Mon=bit0 .. Sun=bit6)

        fun dayBit(dayOfWeek: DayOfWeek): Int = 1 shl (dayOfWeek.value - 1)
    }
}
