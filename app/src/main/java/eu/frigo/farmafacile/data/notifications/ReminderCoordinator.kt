package eu.frigo.farmafacile.data.notifications

import eu.frigo.farmafacile.core.utils.DosageScheduleCalculator
import eu.frigo.farmafacile.core.utils.EffectiveExpiryCalculator
import eu.frigo.farmafacile.domain.model.DosageScheduleMode
import eu.frigo.farmafacile.domain.model.IntervalAnchorMode
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.DoseLogRepository
import eu.frigo.farmafacile.domain.repository.MedicineListRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single source of truth for reconciling medicine reminders (expiry & dosage) against the DB.
 * Tracks scheduled alarm URIs in [ScheduledAlarmStore] so obsolete alarms (edited dates/times,
 * disabled dosage, quantity 0, deleted medicines, or deleted lists) are reliably cancelled.
 */
@Singleton
class ReminderCoordinator @Inject constructor(
    private val userMedicineRepository: UserMedicineRepository,
    private val medicineListRepository: MedicineListRepository,
    private val doseLogRepository: DoseLogRepository,
    private val settingsRepository: SettingsRepository,
    private val alarmGateway: AlarmGateway,
    private val alarmStore: ScheduledAlarmStore,
    private val clock: Clock
) : ReminderScheduler {

    private val reconcileMutex = Mutex()

    override suspend fun reconcileAll() = reconcileMutex.withLock {
        val activeMedicines = userMedicineRepository.getAllActiveMedicines().first()
        val listsById = medicineListRepository.getAllLists().first().associateBy { it.id }
        val configuredLeadDays = settingsRepository.getExpiryReminderDays().first()
        val paoRecalculationEnabled = settingsRepository.isPaoRecalculationEnabled().first()
        val thresholds = AlarmKeySpec.expiryThresholdsFor(configuredLeadDays)

        val desiredUris = mutableSetOf<String>()
        for (medicine in activeMedicines) {
            if (!medicine.isDeleted && medicine.quantity > 0) {
                val listName = listsById[medicine.listId]?.name ?: "Lista"
                desiredUris += scheduleForActiveMedicine(
                    medicine = medicine,
                    listName = listName,
                    expiryThresholds = thresholds,
                    paoRecalculationEnabled = paoRecalculationEnabled
                )
            }
        }

        val previousUris = alarmStore.getScheduledUris()
        val obsoleteUris = previousUris - desiredUris
        for (uri in obsoleteUris) {
            alarmGateway.cancelAlarmByUri(uri)
        }

        alarmStore.saveScheduledUris(desiredUris)
    }

    override suspend fun syncMedicineReminders(medicineId: String) = reconcileMutex.withLock {
        val medicine = userMedicineRepository.getMedicineById(medicineId)
        val prefix = AlarmKeySpec.medicinePrefix(medicineId)
        val previousUris = alarmStore.getScheduledUris()
        val previousForMed = previousUris.filter { it.startsWith(prefix) }.toSet()

        val desiredForMed = if (medicine != null && !medicine.isDeleted && medicine.quantity > 0) {
            val listName = medicineListRepository.getListById(medicine.listId)?.name ?: "Lista"
            val configuredLeadDays = settingsRepository.getExpiryReminderDays().first()
            val paoRecalculationEnabled = settingsRepository.isPaoRecalculationEnabled().first()
            val thresholds = AlarmKeySpec.expiryThresholdsFor(configuredLeadDays)
            scheduleForActiveMedicine(
                medicine = medicine,
                listName = listName,
                expiryThresholds = thresholds,
                paoRecalculationEnabled = paoRecalculationEnabled
            )
        } else {
            emptySet()
        }

        val obsoleteForMed = previousForMed - desiredForMed
        for (uri in obsoleteForMed) {
            alarmGateway.cancelAlarmByUri(uri)
        }

        val updatedAllUris = (previousUris - previousForMed) + desiredForMed
        alarmStore.saveScheduledUris(updatedAllUris)
    }

    override suspend fun cancelMedicineReminders(medicineId: String) = reconcileMutex.withLock {
        val prefix = AlarmKeySpec.medicinePrefix(medicineId)
        val previousUris = alarmStore.getScheduledUris()
        val toCancel = previousUris.filter { it.startsWith(prefix) }.toSet()

        for (uri in toCancel) {
            alarmGateway.cancelAlarmByUri(uri)
        }

        if (toCancel.isNotEmpty()) {
            alarmStore.saveScheduledUris(previousUris - toCancel)
        }
    }

    private suspend fun scheduleForActiveMedicine(
        medicine: UserMedicine,
        listName: String,
        expiryThresholds: List<Int>,
        paoRecalculationEnabled: Boolean
    ): Set<String> {
        val scheduled = mutableSetOf<String>()
        val nowMillis = clock.millis()
        val nowZoned = ZonedDateTime.now(clock)
        val today = LocalDate.now(clock)

        // 1. Expiry reminders at 09:00 on each configured threshold day (respecting PAO after opening)
        val expiry = EffectiveExpiryCalculator.calculate(
            packageExpiryDate = medicine.expiryDate,
            openedDate = medicine.openedDate,
            paoDays = medicine.paoDays,
            referenceDate = today,
            recalculateOnOpen = paoRecalculationEnabled
        ).effectiveExpiryDate
        if (expiry != null) {
            for (daysBefore in expiryThresholds) {
                val reminderDate = expiry.minusDays(daysBefore.toLong())
                if (!reminderDate.isBefore(today)) {
                    val triggerDateTime = reminderDate.atTime(9, 0)
                    val triggerMillis = triggerDateTime.atZone(clock.zone).toInstant().toEpochMilli()
                    if (triggerMillis > nowMillis) {
                        scheduled += alarmGateway.scheduleExpiryAlarm(
                            medicine = medicine,
                            listName = listName,
                            daysBefore = daysBefore,
                            triggerAtMillis = triggerMillis
                        )
                    }
                }
            }
        }

        // 2. Dosage reminders (TIMES_PER_DAY and EVERY_N_HOURS fixed/dynamic)
        val schedule = medicine.dosageSchedule
        if (schedule != null && schedule.isActive) {
            val lastTakenAt = if (
                schedule.effectiveMode == DosageScheduleMode.EVERY_N_HOURS &&
                schedule.effectiveIntervalAnchorMode == IntervalAnchorMode.FROM_LAST_INTAKE
            ) {
                doseLogRepository.getLatestTakenTimestamp(medicine.id)?.let { Instant.ofEpochMilli(it) }
            } else {
                null
            }

            val nextSlots = DosageScheduleCalculator.computeNextOccurrences(
                schedule = schedule,
                now = nowZoned,
                lastTakenAt = lastTakenAt
            )
            for (slot in nextSlots) {
                scheduled += alarmGateway.scheduleDosageAlarm(
                    medicine = medicine,
                    timeStr = slot.slotKey,
                    scheduledTimeIso = slot.scheduledTimeIso,
                    triggerAtMillis = slot.triggerAt.toInstant().toEpochMilli()
                )
            }
        }

        return scheduled
    }
}
