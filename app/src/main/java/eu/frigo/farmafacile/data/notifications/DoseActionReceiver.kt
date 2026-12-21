package eu.frigo.farmafacile.data.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.AndroidEntryPoint
import eu.frigo.farmafacile.core.utils.DoseScheduleKeyFormatter
import eu.frigo.farmafacile.di.IoDispatcher
import eu.frigo.farmafacile.domain.model.DoseStatus
import eu.frigo.farmafacile.domain.repository.DoseLogRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Clock
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@AndroidEntryPoint
class DoseActionReceiver : BroadcastReceiver() {

    @Inject
    lateinit var doseLogRepository: DoseLogRepository

    @Inject
    lateinit var userMedicineRepository: UserMedicineRepository

    @Inject
    lateinit var reminderScheduler: ReminderScheduler

    @Inject
    lateinit var alarmGateway: AlarmGateway

    @Inject
    lateinit var clock: Clock

    @Inject
    @IoDispatcher
    lateinit var ioDispatcher: CoroutineDispatcher

    override fun onReceive(context: Context, intent: Intent) {
        handleReceive(context, intent)
    }

    internal fun handleReceive(context: Context, intent: Intent) {
        val medicineId = intent.getStringExtra(NotificationHelper.EXTRA_MEDICINE_ID) ?: return
        val medicineName = intent.getStringExtra(NotificationHelper.EXTRA_MEDICINE_NAME) ?: ""
        val scheduledTime = DoseScheduleKeyFormatter.normalize(
            intent.getStringExtra(NotificationHelper.EXTRA_SCHEDULED_TIME) ?: ""
        )
        val instructions = intent.getStringExtra(NotificationHelper.EXTRA_INSTRUCTIONS)
        val notificationId = intent.getIntExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, -1)

        // Cancel the active notification immediately
        if (notificationId != -1) {
            NotificationManagerCompat.from(context).cancel(notificationId)
        }

        if (intent.action == NotificationHelper.ACTION_DOSE_SNOOZE) {
            val triggerAt = clock.millis() + TimeUnit.MINUTES.toMillis(NotificationHelper.DEFAULT_SNOOZE_MINUTES)
            alarmGateway.scheduleSnoozeAlarm(
                medicineId = medicineId,
                medicineName = medicineName,
                scheduledTimeIso = scheduledTime,
                instructions = instructions,
                triggerAtMillis = triggerAt
            )
            return
        }

        val status = when (intent.action) {
            NotificationHelper.ACTION_DOSE_TAKEN -> DoseStatus.TAKEN
            NotificationHelper.ACTION_DOSE_SKIPPED -> DoseStatus.SKIPPED
            else -> return
        }

        val pendingResult = goAsync()
        CoroutineScope(ioDispatcher).launch {
            try {
                doseLogRepository.logDose(medicineId, medicineName, scheduledTime, status)

                if (status == DoseStatus.TAKEN) {
                    val medicine = userMedicineRepository.getMedicineById(medicineId)
                    if (medicine != null &&
                        medicine.dosageSchedule?.decrementQuantityOnTake == true &&
                        medicine.quantity > 0
                    ) {
                        userMedicineRepository.insertOrUpdateMedicine(
                            medicine.copy(
                                quantity = (medicine.quantity - 1).coerceAtLeast(0),
                                updatedAt = clock.millis()
                            )
                        )
                    }
                }

                // Reconcile reminders (critical for EVERY_N_HOURS FROM_LAST_INTAKE and quantity == 0)
                reminderScheduler.syncMedicineReminders(medicineId)
            } finally {
                pendingResult?.finish()
            }
        }
    }
}
