package eu.frigo.farmafacile.testing

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Mutable [Clock] for deterministic instrumentation and end-to-end tests.
 */
class MutableTestClock(
    private var currentInstant: Instant = Instant.parse("2026-12-20T09:00:00Z"),
    private val zoneId: ZoneId = ZoneOffset.UTC
) : Clock() {

    fun setInstant(instant: Instant) {
        currentInstant = instant
    }

    fun advanceSeconds(seconds: Long) {
        currentInstant = currentInstant.plusSeconds(seconds)
    }

    override fun getZone(): ZoneId = zoneId

    override fun withZone(zone: ZoneId): Clock = MutableTestClock(currentInstant, zone)

    override fun instant(): Instant = currentInstant
}
