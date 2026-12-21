package eu.frigo.farmafacile.data.notifications

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import eu.frigo.farmafacile.domain.model.DosageSchedule
import eu.frigo.farmafacile.domain.model.DoseStatus
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.DoseLogRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlarmAndDoseReceiversTest {

    private lateinit var context: Context
    private val fixedClock: Clock = Clock.fixed(
        Instant.parse("2026-12-21T08:00:00Z"),
        ZoneOffset.UTC
    )

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `AlarmScheduler falls back gracefully when exact alarms permission is denied`() {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarmManager = shadowOf(alarmManager)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        val scheduler = AlarmScheduler(context, fixedClock)
        val med = UserMedicine(id = "med-1", listId = "list-1", name = "Tachipirina")
        val triggerAt = fixedClock.millis() + 60_000L

        val uri = scheduler.scheduleDosageAlarm(med, "08:00", "2026-12-21T08:01", triggerAt)
        assertTrue(uri.contains("med-1"))
        val scheduled = shadowAlarmManager.nextScheduledAlarm
        assertNotNull(scheduled)
        assertEquals(triggerAt, scheduled!!.triggerAtTime)
    }

    @Test
    fun `BootCompletedReceiver reconciles reminders when exact alarm permission state changes`() {
        val reminderScheduler = mockk<ReminderScheduler>(relaxed = true)
        val receiver = BootCompletedReceiver().apply {
            this.reminderScheduler = reminderScheduler
            this.ioDispatcher = Dispatchers.Unconfined
        }

        receiver.handleReceive(
            context,
            Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
        )

        coVerify(exactly = 1) { reminderScheduler.reconcileAll() }
    }

    @Test
    fun `DoseActionReceiver schedules 15-minute snooze alarm on ACTION_DOSE_SNOOZE`() {
        val alarmGateway = mockk<AlarmGateway>(relaxed = true)
        val receiver = DoseActionReceiver().apply {
            this.doseLogRepository = mockk(relaxed = true)
            this.userMedicineRepository = mockk(relaxed = true)
            this.reminderScheduler = mockk(relaxed = true)
            this.alarmGateway = alarmGateway
            this.clock = fixedClock
            this.ioDispatcher = Dispatchers.Unconfined
        }

        val intent = Intent(NotificationHelper.ACTION_DOSE_SNOOZE).apply {
            putExtra(NotificationHelper.EXTRA_MEDICINE_ID, "med-1")
            putExtra(NotificationHelper.EXTRA_MEDICINE_NAME, "Antibiotico")
            putExtra(NotificationHelper.EXTRA_SCHEDULED_TIME, "2026-12-21T08:00")
            putExtra(NotificationHelper.EXTRA_INSTRUCTIONS, "1 compressa")
            putExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, 42)
        }

        receiver.handleReceive(context, intent)

        val expectedTrigger = fixedClock.millis() + 15L * 60L * 1000L
        verify(exactly = 1) {
            alarmGateway.scheduleSnoozeAlarm(
                medicineId = "med-1",
                medicineName = "Antibiotico",
                scheduledTimeIso = "2026-12-21T08:00",
                instructions = "1 compressa",
                triggerAtMillis = expectedTrigger
            )
        }
    }

    @Test
    fun `DoseActionReceiver TAKEN logs dose, decrements quantity when enabled, and resyncs reminders`() {
        val doseLogRepo = mockk<DoseLogRepository>(relaxed = true)
        val userMedRepo = mockk<UserMedicineRepository>(relaxed = true)
        val reminderScheduler = mockk<ReminderScheduler>(relaxed = true)
        val med = UserMedicine(
            id = "med-abx",
            listId = "list-1",
            name = "Amoxicillina",
            quantity = 12,
            dosageSchedule = DosageSchedule(
                times = listOf("08:00"),
                isActive = true,
                decrementQuantityOnTake = true
            )
        )
        coEvery { userMedRepo.getMedicineById("med-abx") } returns med
        val savedSlot = slot<UserMedicine>()
        coEvery { userMedRepo.insertOrUpdateMedicine(capture(savedSlot)) } returns Unit

        val receiver = DoseActionReceiver().apply {
            this.doseLogRepository = doseLogRepo
            this.userMedicineRepository = userMedRepo
            this.reminderScheduler = reminderScheduler
            this.alarmGateway = mockk(relaxed = true)
            this.clock = fixedClock
            this.ioDispatcher = Dispatchers.Unconfined
        }

        val intent = Intent(NotificationHelper.ACTION_DOSE_TAKEN).apply {
            putExtra(NotificationHelper.EXTRA_MEDICINE_ID, "med-abx")
            putExtra(NotificationHelper.EXTRA_MEDICINE_NAME, "Amoxicillina")
            putExtra(NotificationHelper.EXTRA_SCHEDULED_TIME, "2026-12-21T08:00")
            putExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, 100)
        }

        receiver.handleReceive(context, intent)

        coVerify(exactly = 1) {
            doseLogRepo.logDose("med-abx", "Amoxicillina", "2026-12-21T08:00", DoseStatus.TAKEN)
        }
        assertEquals(11, savedSlot.captured.quantity)
        coVerify(exactly = 1) { reminderScheduler.syncMedicineReminders("med-abx") }
    }
}
