package eu.frigo.farmafacile.data.notifications

/**
 * Pure Kotlin specification for collision-free alarm URIs, request codes, and notification IDs.
 */
object AlarmKeySpec {
    const val SCHEME = "farmafacile"
    const val HOST_MED = "med"
    const val HOST_DOSE_ACTION = "dose-action"
    const val SEGMENT_EXPIRY = "expiry"
    const val SEGMENT_DOSAGE = "dosage"
    const val SEGMENT_SNOOZE = "snooze"

    fun medicinePrefix(medicineId: String): String = "$SCHEME://$HOST_MED/$medicineId/"

    fun expiryUri(medicineId: String, daysBefore: Int): String =
        "$SCHEME://$HOST_MED/$medicineId/$SEGMENT_EXPIRY/$daysBefore"

    fun dosageUri(medicineId: String, timeStr: String): String =
        "$SCHEME://$HOST_MED/$medicineId/$SEGMENT_DOSAGE/$timeStr"

    fun snoozeUri(medicineId: String, scheduledTime: String): String =
        "$SCHEME://$HOST_MED/$medicineId/$SEGMENT_SNOOZE/$scheduledTime"

    fun doseActionUri(action: String, medicineId: String, scheduledTime: String): String =
        "$SCHEME://$HOST_DOSE_ACTION/$action/$medicineId/$scheduledTime"

    fun isExpiryUri(uri: String): Boolean = uri.contains("/$SEGMENT_EXPIRY/")

    fun isDosageUri(uri: String): Boolean = uri.contains("/$SEGMENT_DOSAGE/")

    fun isSnoozeUri(uri: String): Boolean = uri.contains("/$SEGMENT_SNOOZE/")

    /**
     * Produces a stable, positive Int in [1, Int.MAX_VALUE] without collapsing negative hashes to 0.
     */
    fun stablePositiveId(key: String): Int {
        val masked = key.hashCode() and 0x7FFFFFFF
        return if (masked == 0) 1 else masked
    }

    /**
     * Builds the descending list of expiry notification thresholds (in days before expiry)
     * starting from the user's configured lead time, always including standard intermediate
     * checkpoints below it and day 0.
     */
    fun expiryThresholdsFor(configuredLeadDays: Int): List<Int> {
        val safeLead = configuredLeadDays.coerceAtLeast(0)
        val standardCheckpoints = listOf(30, 15, 7, 0)
        return (standardCheckpoints.filter { it <= safeLead } + safeLead)
            .distinct()
            .sortedDescending()
    }
}
