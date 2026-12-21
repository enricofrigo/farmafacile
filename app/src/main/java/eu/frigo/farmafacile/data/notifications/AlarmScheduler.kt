package eu.frigo.farmafacile.data.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.frigo.farmafacile.core.utils.DoseScheduleKeyFormatter
import eu.frigo.farmafacile.domain.model.UserMedicine
import java.time.Clock
import java.time.LocalDateTime
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Low-level gateway over Android's AlarmManager, abstracted for JVM unit testing.
 */
interface AlarmGateway {
    fun scheduleExpiryAlarm(
        medicine: UserMedicine,
        listName: String,
        daysBefore: Int,
        triggerAtMillis: Long
    ): String

    fun scheduleDosageAlarm(
        medicine: UserMedicine,
        timeStr: String,
        scheduledTimeIso: String,
        triggerAtMillis: Long
    ): String

    fun scheduleSnoozeAlarm(
        medicineId: String,
        medicineName: String,
        scheduledTimeIso: String,
        instructions: String?,
        triggerAtMillis: Long
    ): String

    fun cancelAlarmByUri(uriString: String)
}

@Singleton
class AlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock
) : AlarmGateway {

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    companion object {
        const val ACTION_EXPIRY_ALARM = "eu.frigo.farmafacile.ACTION_EXPIRY_ALARM"
        const val ACTION_DOSAGE_ALARM = "eu.frigo.farmafacile.ACTION_DOSAGE_ALARM"

        const val EXTRA_TYPE = "extra_alarm_type"
        const val TYPE_EXPIRY = "type_expiry"
        const val TYPE_DOSAGE = "type_dosage"

        const val EXTRA_MEDICINE_ID = "extra_med_id"
        const val EXTRA_MEDICINE_NAME = "extra_med_name"
        const val EXTRA_LIST_NAME = "extra_list_name"
        const val EXTRA_DAYS_REMAINING = "extra_days_remaining"
        const val EXTRA_SCHEDULED_TIME = "extra_scheduled_time"
        const val EXTRA_DOSAGE_TIME = "extra_dosage_time"
        const val EXTRA_INSTRUCTIONS = "extra_instructions"
    }

    override fun scheduleExpiryAlarm(
        medicine: UserMedicine,
        listName: String,
        daysBefore: Int,
        triggerAtMillis: Long
    ): String {
        val uriString = AlarmKeySpec.expiryUri(medicine.id, daysBefore)
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_EXPIRY_ALARM
            data = Uri.parse(uriString)
            putExtra(EXTRA_TYPE, TYPE_EXPIRY)
            putExtra(EXTRA_MEDICINE_ID, medicine.id)
            putExtra(EXTRA_MEDICINE_NAME, medicine.name)
            putExtra(EXTRA_LIST_NAME, listName)
            putExtra(EXTRA_DAYS_REMAINING, daysBefore.toLong())
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            AlarmKeySpec.stablePositiveId(uriString),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        setExactAlarm(triggerAtMillis, pendingIntent)
        return uriString
    }

    override fun scheduleDosageAlarm(
        medicine: UserMedicine,
        timeStr: String,
        scheduledTimeIso: String,
        triggerAtMillis: Long
    ): String {
        val uriString = AlarmKeySpec.dosageUri(medicine.id, timeStr)
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_DOSAGE_ALARM
            data = Uri.parse(uriString)
            putExtra(EXTRA_TYPE, TYPE_DOSAGE)
            putExtra(EXTRA_MEDICINE_ID, medicine.id)
            putExtra(EXTRA_MEDICINE_NAME, medicine.name)
            putExtra(EXTRA_SCHEDULED_TIME, scheduledTimeIso)
            putExtra(EXTRA_DOSAGE_TIME, timeStr)
            putExtra(EXTRA_INSTRUCTIONS, medicine.dosageSchedule?.instructions)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            AlarmKeySpec.stablePositiveId(uriString),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        setExactAlarm(triggerAtMillis, pendingIntent)
        return uriString
    }

    override fun scheduleSnoozeAlarm(
        medicineId: String,
        medicineName: String,
        scheduledTimeIso: String,
        instructions: String?,
        triggerAtMillis: Long
    ): String {
        val uriString = AlarmKeySpec.snoozeUri(medicineId, scheduledTimeIso)
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_DOSAGE_ALARM
            data = Uri.parse(uriString)
            putExtra(EXTRA_TYPE, TYPE_DOSAGE)
            putExtra(EXTRA_MEDICINE_ID, medicineId)
            putExtra(EXTRA_MEDICINE_NAME, medicineName)
            putExtra(EXTRA_SCHEDULED_TIME, scheduledTimeIso)
            putExtra(EXTRA_DOSAGE_TIME, "snooze")
            putExtra(EXTRA_INSTRUCTIONS, instructions)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            AlarmKeySpec.stablePositiveId(uriString),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        setExactAlarm(triggerAtMillis, pendingIntent)
        return uriString
    }

    override fun cancelAlarmByUri(uriString: String) {
        val action = when {
            AlarmKeySpec.isExpiryUri(uriString) -> ACTION_EXPIRY_ALARM
            AlarmKeySpec.isDosageUri(uriString) || AlarmKeySpec.isSnoozeUri(uriString) -> ACTION_DOSAGE_ALARM
            else -> return
        }
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            this.action = action
            data = Uri.parse(uriString)
        }
        val existingPendingIntent = PendingIntent.getBroadcast(
            context,
            AlarmKeySpec.stablePositiveId(uriString),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (existingPendingIntent != null) {
            alarmManager.cancel(existingPendingIntent)
            existingPendingIntent.cancel()
        }
    }

    /**
     * Schedules the next daily occurrence for a single dosage time slot strictly after now.
     * Used by AlarmReceiver immediately after firing so dosage reminders recur every day.
     */
    fun scheduleNextDosageOccurrence(medicine: UserMedicine, timeStr: String): String? {
        val schedule = medicine.dosageSchedule ?: return null
        if (!schedule.isActive || timeStr !in schedule.times) return null
        val localTime = runCatching { LocalTime.parse(timeStr) }.getOrNull() ?: return null

        val now = LocalDateTime.now(clock)
        var targetDateTime = now.toLocalDate().atTime(localTime)
        if (!targetDateTime.isAfter(now)) {
            targetDateTime = targetDateTime.plusDays(1)
        }

        val triggerMillis = targetDateTime.atZone(clock.zone).toInstant().toEpochMilli()
        return scheduleDosageAlarm(
            medicine = medicine,
            timeStr = timeStr,
            scheduledTimeIso = DoseScheduleKeyFormatter.format(targetDateTime),
            triggerAtMillis = triggerMillis
        )
    }

    private fun setExactAlarm(triggerMillis: Long, pendingIntent: PendingIntent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
            }
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
        }
    }
}
