package eu.frigo.farmafacile.core.utils

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Single canonical formatter for DoseLog scheduledTime keys: ISO-8601 truncated to minutes
 * (e.g. "2026-11-27T08:00").
 */
object DoseScheduleKeyFormatter {
    private val FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

    fun format(dateTime: LocalDateTime): String =
        dateTime.truncatedTo(ChronoUnit.MINUTES).format(FORMATTER)

    fun format(date: LocalDate, time: LocalTime): String =
        format(LocalDateTime.of(date, time))

    fun format(date: LocalDate, timeStr: String): String {
        val parsedTime = runCatching { LocalTime.parse(timeStr.trim()) }.getOrNull()
        return if (parsedTime != null) {
            format(date, parsedTime)
        } else {
            normalize("${date}T${timeStr.trim()}")
        }
    }

    /**
     * Normalizes legacy formats such as "2026-11-27 08:00" or "2026-11-27T08:00:00"
     * into the canonical "yyyy-MM-dd'T'HH:mm" key.
     */
    fun normalize(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return trimmed
        val isoCandidate = trimmed.replace(' ', 'T')
        val parsed = runCatching { LocalDateTime.parse(isoCandidate) }.getOrNull()
        if (parsed != null) return format(parsed)
        return if (isoCandidate.length >= 16) isoCandidate.substring(0, 16) else isoCandidate
    }
}
