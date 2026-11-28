package eu.frigo.farmafacile.domain.scheduler

/**
 * Domain-level contract for reconciling and managing medicine reminders (expiry & dosage).
 * Keeps presentation and use cases decoupled from Android's AlarmManager implementation.
 */
interface ReminderScheduler {
    /**
     * Reconciles all scheduled reminders against the current database state:
     * cancels obsolete reminders and schedules any missing active ones.
     */
    suspend fun reconcileAll()

    /**
     * Reconciles reminders for a single medicine after creation or modification.
     */
    suspend fun syncMedicineReminders(medicineId: String)

    /**
     * Cancels all reminders associated with a given medicine (e.g. after deletion).
     */
    suspend fun cancelMedicineReminders(medicineId: String)
}
