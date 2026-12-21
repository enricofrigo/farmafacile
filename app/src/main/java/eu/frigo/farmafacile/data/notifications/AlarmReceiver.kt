package eu.frigo.farmafacile.data.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import eu.frigo.farmafacile.di.IoDispatcher
import eu.frigo.farmafacile.domain.repository.MedicineListRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class AlarmReceiver : BroadcastReceiver() {

    @Inject
    lateinit var userMedicineRepository: UserMedicineRepository

    @Inject
    lateinit var medicineListRepository: MedicineListRepository

    @Inject
    lateinit var alarmScheduler: AlarmScheduler

    @Inject
    lateinit var reminderScheduler: ReminderScheduler

    @Inject
    @IoDispatcher
    lateinit var ioDispatcher: CoroutineDispatcher

    override fun onReceive(context: Context, intent: Intent) {
        val type = intent.getStringExtra(AlarmScheduler.EXTRA_TYPE) ?: return
        val medicineId = intent.getStringExtra(AlarmScheduler.EXTRA_MEDICINE_ID)
            ?.takeIf { it.isNotBlank() } ?: return

        val pendingResult = goAsync()
        CoroutineScope(ioDispatcher).launch {
            try {
                val medicine = userMedicineRepository.getMedicineById(medicineId)
                if (medicine == null || medicine.isDeleted || medicine.quantity <= 0) {
                    reminderScheduler.cancelMedicineReminders(medicineId)
                    return@launch
                }

                when (type) {
                    AlarmScheduler.TYPE_EXPIRY -> {
                        if (medicine.expiryDate == null) {
                            reminderScheduler.syncMedicineReminders(medicineId)
                            return@launch
                        }
                        val listName = medicineListRepository.getListById(medicine.listId)?.name
                            ?: intent.getStringExtra(AlarmScheduler.EXTRA_LIST_NAME)
                            ?: "Lista"
                        val daysRemaining = intent.getLongExtra(AlarmScheduler.EXTRA_DAYS_REMAINING, 0L)
                        val notificationKey = AlarmKeySpec.expiryUri(medicineId, daysRemaining.toInt())
                        val notificationId = AlarmKeySpec.stablePositiveId(notificationKey)

                        NotificationHelper.showExpiryNotification(
                            context = context,
                            notificationId = notificationId,
                            medicineName = medicine.name,
                            daysRemaining = daysRemaining,
                            listName = listName
                        )
                    }

                    AlarmScheduler.TYPE_DOSAGE -> {
                        val schedule = medicine.dosageSchedule
                        val dosageTime = intent.getStringExtra(AlarmScheduler.EXTRA_DOSAGE_TIME)
                        val scheduledTime = intent.getStringExtra(AlarmScheduler.EXTRA_SCHEDULED_TIME) ?: ""

                        val isSnooze = dosageTime == "snooze"
                        val isSlotStillActive = schedule != null &&
                            schedule.isActive &&
                            (isSnooze ||
                                dosageTime == null ||
                                dosageTime.startsWith("interval_") ||
                                dosageTime in schedule.times)

                        if (!isSlotStillActive) {
                            reminderScheduler.syncMedicineReminders(medicineId)
                            return@launch
                        }

                        val notificationKey = AlarmKeySpec.dosageUri(
                            medicineId,
                            dosageTime ?: scheduledTime
                        )
                        val notificationId = AlarmKeySpec.stablePositiveId(notificationKey)

                        NotificationHelper.showDosageNotification(
                            context = context,
                            notificationId = notificationId,
                            medicineId = medicineId,
                            medicineName = medicine.name,
                            scheduledTime = scheduledTime,
                            instructions = schedule?.instructions
                        )

                        // Reconcile so the next occurrence (daily or interval-based) is reliably scheduled
                        if (!isSnooze) {
                            reminderScheduler.syncMedicineReminders(medicineId)
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
