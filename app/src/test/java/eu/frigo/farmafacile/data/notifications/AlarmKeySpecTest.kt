package eu.frigo.farmafacile.data.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class AlarmKeySpecTest {

    @Test
    fun `stablePositiveId never collapses negative hashes to zero`() {
        // Generate 500 UUID-based URIs (roughly half have negative hashCodes)
        val uris = (1..500).map { AlarmKeySpec.expiryUri(UUID.randomUUID().toString(), 7) }
        val negativeHashCount = uris.count { it.hashCode() < 0 }
        assertTrue("Expected negative hashCodes in sample", negativeHashCount > 100)

        val ids = uris.map { AlarmKeySpec.stablePositiveId(it) }
        assertTrue("All IDs must be strictly positive", ids.all { it >= 1 })
        // Virtually zero collisions across 500 distinct keys
        assertTrue("Expected near-zero collisions, got ${ids.toSet().size}/500", ids.toSet().size >= 498)
    }

    @Test
    fun `stablePositiveId handles Int MIN_VALUE hashCode safely`() {
        // "polygenelubricants" has hashCode == Int.MIN_VALUE in Java/Kotlin
        assertEquals(Int.MIN_VALUE, "polygenelubricants".hashCode())
        val id = AlarmKeySpec.stablePositiveId("polygenelubricants")
        assertTrue(id >= 1)
    }

    @Test
    fun `URIs uniquely distinguish medicines, types, slots and actions`() {
        val u1 = AlarmKeySpec.expiryUri("med-1", 7)
        val u2 = AlarmKeySpec.expiryUri("med-2", 7)
        val u3 = AlarmKeySpec.expiryUri("med-1", 15)
        val u4 = AlarmKeySpec.dosageUri("med-1", "08:00")
        val u5 = AlarmKeySpec.dosageUri("med-1", "20:00")
        val a1 = AlarmKeySpec.doseActionUri(NotificationHelper.ACTION_DOSE_TAKEN, "med-1", "2026-11-27T08:00")
        val a2 = AlarmKeySpec.doseActionUri(NotificationHelper.ACTION_DOSE_SKIPPED, "med-1", "2026-11-27T08:00")

        val all = setOf(u1, u2, u3, u4, u5, a1, a2)
        assertEquals(7, all.size)
        assertNotEquals(
            AlarmKeySpec.stablePositiveId(a1),
            AlarmKeySpec.stablePositiveId(a2)
        )
    }

    @Test
    fun `expiryThresholdsFor respects configured lead days`() {
        assertEquals(listOf(30, 15, 7, 0), AlarmKeySpec.expiryThresholdsFor(30))
        assertEquals(listOf(15, 7, 0), AlarmKeySpec.expiryThresholdsFor(15))
        assertEquals(listOf(60, 30, 15, 7, 0), AlarmKeySpec.expiryThresholdsFor(60))
        assertEquals(listOf(7, 0), AlarmKeySpec.expiryThresholdsFor(7))
        assertEquals(listOf(3, 0), AlarmKeySpec.expiryThresholdsFor(3))
        assertEquals(listOf(0), AlarmKeySpec.expiryThresholdsFor(0))
    }
}
