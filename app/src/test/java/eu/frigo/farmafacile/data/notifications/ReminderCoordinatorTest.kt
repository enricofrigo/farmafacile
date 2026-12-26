package eu.frigo.farmafacile.data.notifications

import eu.frigo.farmafacile.domain.model.DosageSchedule
import eu.frigo.farmafacile.domain.model.DosageScheduleMode
import eu.frigo.farmafacile.domain.model.IntervalAnchorMode
import eu.frigo.farmafacile.domain.model.MedicineList
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.DoseLogRepository
import eu.frigo.farmafacile.domain.repository.MedicineListRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class ReminderCoordinatorTest {

    private val fixedClock: Clock = Clock.fixed(
        Instant.parse("2026-11-27T08:00:00Z"),
        ZoneOffset.UTC
    )

    private lateinit var userMedicineRepository: UserMedicineRepository
    private lateinit var medicineListRepository: MedicineListRepository
    private lateinit var doseLogRepository: DoseLogRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var fakeGateway: FakeAlarmGateway
    private lateinit var fakeStore: InMemoryAlarmStore
    private lateinit var coordinator: ReminderCoordinator

    private val defaultList = MedicineList(
        id = "list-1",
        name = "Casa",
        createdAt = 1000L,
        updatedAt = 1000L
    )

    @Before
    fun setup() {
        userMedicineRepository = mockk()
        medicineListRepository = mockk()
        doseLogRepository = mockk(relaxed = true)
        settingsRepository = mockk()
        fakeGateway = FakeAlarmGateway()
        fakeStore = InMemoryAlarmStore()

        every { settingsRepository.getExpiryReminderDays() } returns flowOf(30)
        every { settingsRepository.isPaoRecalculationEnabled() } returns flowOf(true)
        every { medicineListRepository.getAllLists() } returns flowOf(listOf(defaultList))
        coEvery { medicineListRepository.getListById("list-1") } returns defaultList
        coEvery { doseLogRepository.getLatestTakenTimestamp(any()) } returns null

        coordinator = ReminderCoordinator(
            userMedicineRepository = userMedicineRepository,
            medicineListRepository = medicineListRepository,
            doseLogRepository = doseLogRepository,
            settingsRepository = settingsRepository,
            alarmGateway = fakeGateway,
            alarmStore = fakeStore,
            clock = fixedClock
        )
    }

    @Test
    fun `reconcileAll schedules future expiry reminders and daily dosage alarms`() = runTest {
        val med = sampleMedicine(
            id = "med-1",
            expiryDate = LocalDate.of(2026, 12, 31),
            dosageTimes = listOf("08:00", "20:00")
        )
        every { userMedicineRepository.getAllActiveMedicines() } returns flowOf(listOf(med))

        coordinator.reconcileAll()

        // Expiry 2026-12-31 with thresholds [30, 15, 7, 0] -> all 4 are in the future from 2026-11-27T08:00Z
        // Dosage 08:00 (already equal to now -> scheduled for 2026-11-28T08:00) and 20:00 (today 2026-11-27T20:00)
        val expectedUris = setOf(
            AlarmKeySpec.expiryUri("med-1", 30),
            AlarmKeySpec.expiryUri("med-1", 15),
            AlarmKeySpec.expiryUri("med-1", 7),
            AlarmKeySpec.expiryUri("med-1", 0),
            AlarmKeySpec.dosageUri("med-1", "08:00"),
            AlarmKeySpec.dosageUri("med-1", "20:00")
        )
        assertEquals(expectedUris, fakeStore.getScheduledUris())
        assertEquals("2026-11-28T08:00", fakeGateway.scheduledDosageIso[AlarmKeySpec.dosageUri("med-1", "08:00")])
        assertEquals("2026-11-27T20:00", fakeGateway.scheduledDosageIso[AlarmKeySpec.dosageUri("med-1", "20:00")])
        assertTrue(fakeGateway.cancelledUris.isEmpty())
    }

    @Test
    fun `syncMedicineReminders cancels removed dosage slots and keeps remaining ones`() = runTest {
        val original = sampleMedicine(
            id = "med-1",
            expiryDate = LocalDate.of(2026, 12, 31),
            dosageTimes = listOf("08:00", "20:00")
        )
        coEvery { userMedicineRepository.getMedicineById("med-1") } returns original
        coordinator.syncMedicineReminders("med-1")

        // User removes 20:00 and adds 14:00
        val edited = original.copy(
            dosageSchedule = DosageSchedule(times = listOf("08:00", "14:00"), isActive = true)
        )
        coEvery { userMedicineRepository.getMedicineById("med-1") } returns edited
        coordinator.syncMedicineReminders("med-1")

        assertEquals(listOf(AlarmKeySpec.dosageUri("med-1", "20:00")), fakeGateway.cancelledUris)
        assertTrue(AlarmKeySpec.dosageUri("med-1", "14:00") in fakeStore.getScheduledUris())
        assertTrue(AlarmKeySpec.dosageUri("med-1", "20:00") !in fakeStore.getScheduledUris())
    }

    @Test
    fun `syncMedicineReminders cancels all alarms when quantity drops to zero`() = runTest {
        val med = sampleMedicine(id = "med-1", expiryDate = LocalDate.of(2026, 12, 31), dosageTimes = listOf("20:00"))
        coEvery { userMedicineRepository.getMedicineById("med-1") } returns med
        coordinator.syncMedicineReminders("med-1")
        val scheduledBefore = fakeStore.getScheduledUris()
        assertTrue(scheduledBefore.isNotEmpty())

        coEvery { userMedicineRepository.getMedicineById("med-1") } returns med.copy(quantity = 0)
        coordinator.syncMedicineReminders("med-1")

        assertEquals(scheduledBefore, fakeGateway.cancelledUris.toSet())
        assertTrue(fakeStore.getScheduledUris().isEmpty())
    }

    @Test
    fun `reconcileAll cancels all alarms for medicines belonging to a deleted list`() = runTest {
        val med1 = sampleMedicine(id = "med-1", expiryDate = LocalDate.of(2026, 12, 31), dosageTimes = listOf("09:00"))
        val med2 = sampleMedicine(id = "med-2", expiryDate = LocalDate.of(2026, 12, 31), dosageTimes = listOf("21:00"))
        every { userMedicineRepository.getAllActiveMedicines() } returns flowOf(listOf(med1, med2))
        coordinator.reconcileAll()

        // List deleted -> med-2 disappears from DB
        every { userMedicineRepository.getAllActiveMedicines() } returns flowOf(listOf(med1))
        coordinator.reconcileAll()

        val cancelled = fakeGateway.cancelledUris.toSet()
        assertTrue(cancelled.all { it.startsWith(AlarmKeySpec.medicinePrefix("med-2")) })
        assertEquals(5, cancelled.size) // 4 expiry + 1 dosage
        assertTrue(fakeStore.getScheduledUris().all { it.startsWith(AlarmKeySpec.medicinePrefix("med-1")) })
    }

    @Test
    fun `cancelMedicineReminders cancels only target medicine alarms`() = runTest {
        val med1 = sampleMedicine(id = "med-1", expiryDate = LocalDate.of(2026, 12, 31), dosageTimes = emptyList())
        val med2 = sampleMedicine(id = "med-2", expiryDate = LocalDate.of(2026, 12, 31), dosageTimes = emptyList())
        every { userMedicineRepository.getAllActiveMedicines() } returns flowOf(listOf(med1, med2))
        coordinator.reconcileAll()

        coordinator.cancelMedicineReminders("med-1")

        assertTrue(fakeGateway.cancelledUris.all { it.startsWith(AlarmKeySpec.medicinePrefix("med-1")) })
        assertEquals(4, fakeGateway.cancelledUris.size)
        assertTrue(fakeStore.getScheduledUris().all { it.startsWith(AlarmKeySpec.medicinePrefix("med-2")) })
    }

    @Test
    fun `reconcileAll schedules expiry alarms based on shorter PAO date when opened`() = runTest {
        // Package expires in 2028, but opened on 2026-11-20 with PAO 30 days -> PAO expiry is 2026-12-20
        val med = sampleMedicine(
            id = "med-pao",
            expiryDate = LocalDate.of(2028, 12, 31),
            dosageTimes = emptyList()
        ).copy(
            openedDate = LocalDate.of(2026, 11, 20),
            paoDays = 30
        )
        every { userMedicineRepository.getAllActiveMedicines() } returns flowOf(listOf(med))

        coordinator.reconcileAll()

        // From 2026-11-27T08:00Z, PAO expiry 2026-12-20 is 23 days away:
        // 30-day reminder (2026-11-20) is in the past; 15, 7, 0 day reminders must be scheduled!
        val expected = setOf(
            AlarmKeySpec.expiryUri("med-pao", 15),
            AlarmKeySpec.expiryUri("med-pao", 7),
            AlarmKeySpec.expiryUri("med-pao", 0)
        )
        assertEquals(expected, fakeStore.getScheduledUris())
    }

    @Test
    fun `reconcileAll uses package expiry when PAO recalculation is disabled`() = runTest {
        every { settingsRepository.isPaoRecalculationEnabled() } returns flowOf(false)
        // Package expires on 2026-12-31, opened with shorter PAO 2026-12-05
        val med = sampleMedicine(
            id = "med-pao-off",
            expiryDate = LocalDate.of(2026, 12, 31),
            dosageTimes = emptyList()
        ).copy(
            openedDate = LocalDate.of(2026, 11, 20),
            paoDays = 15
        )
        every { userMedicineRepository.getAllActiveMedicines() } returns flowOf(listOf(med))

        coordinator.reconcileAll()

        // All 4 thresholds [30, 15, 7, 0] for package expiry 2026-12-31 are in the future from 2026-11-27
        val expected = setOf(
            AlarmKeySpec.expiryUri("med-pao-off", 30),
            AlarmKeySpec.expiryUri("med-pao-off", 15),
            AlarmKeySpec.expiryUri("med-pao-off", 7),
            AlarmKeySpec.expiryUri("med-pao-off", 0)
        )
        assertEquals(expected, fakeStore.getScheduledUris())
    }

    @Test
    fun `reconcileAll schedules EVERY_N_HOURS FROM_LAST_INTAKE based on latest taken dose`() = runTest {
        val med = sampleMedicine(
            id = "med-abx",
            expiryDate = null,
            dosageTimes = emptyList()
        ).copy(
            dosageSchedule = DosageSchedule(
                isActive = true,
                mode = DosageScheduleMode.EVERY_N_HOURS,
                intervalHours = 8,
                intervalAnchorMode = IntervalAnchorMode.FROM_LAST_INTAKE
            )
        )
        every { userMedicineRepository.getAllActiveMedicines() } returns flowOf(listOf(med))
        // Last taken at 07:30Z -> next dose must be 15:30Z (8 hours later)
        coEvery { doseLogRepository.getLatestTakenTimestamp("med-abx") } returns
            Instant.parse("2026-11-27T07:30:00Z").toEpochMilli()

        coordinator.reconcileAll()

        val uri = AlarmKeySpec.dosageUri("med-abx", "interval_8h")
        assertEquals(setOf(uri), fakeStore.getScheduledUris())
        assertEquals("2026-11-27T15:30", fakeGateway.scheduledDosageIso[uri])
    }

    private fun sampleMedicine(
        id: String,
        expiryDate: LocalDate?,
        dosageTimes: List<String>
    ) = UserMedicine(
        id = id,
        listId = "list-1",
        name = "Tachipirina",
        expiryDate = expiryDate,
        quantity = 1,
        dosageSchedule = if (dosageTimes.isNotEmpty()) {
            DosageSchedule(times = dosageTimes, isActive = true)
        } else null,
        createdAt = 1000L,
        updatedAt = 1000L
    )

    private class InMemoryAlarmStore : ScheduledAlarmStore {
        private var uris: Set<String> = emptySet()
        override suspend fun getScheduledUris(): Set<String> = uris
        override suspend fun saveScheduledUris(uris: Set<String>) {
            this.uris = uris
        }
    }

    private class FakeAlarmGateway : AlarmGateway {
        val scheduledExpiry = mutableMapOf<String, Long>()
        val scheduledDosageIso = mutableMapOf<String, String>()
        val cancelledUris = mutableListOf<String>()

        override fun scheduleExpiryAlarm(
            medicine: UserMedicine,
            listName: String,
            daysBefore: Int,
            triggerAtMillis: Long
        ): String {
            val uri = AlarmKeySpec.expiryUri(medicine.id, daysBefore)
            scheduledExpiry[uri] = triggerAtMillis
            return uri
        }

        override fun scheduleDosageAlarm(
            medicine: UserMedicine,
            timeStr: String,
            scheduledTimeIso: String,
            triggerAtMillis: Long
        ): String {
            val uri = AlarmKeySpec.dosageUri(medicine.id, timeStr)
            scheduledDosageIso[uri] = scheduledTimeIso
            return uri
        }

        override fun scheduleSnoozeAlarm(
            medicineId: String,
            medicineName: String,
            scheduledTimeIso: String,
            instructions: String?,
            triggerAtMillis: Long
        ): String {
            val uri = AlarmKeySpec.snoozeUri(medicineId, scheduledTimeIso)
            scheduledDosageIso[uri] = scheduledTimeIso
            return uri
        }

        override fun cancelAlarmByUri(uriString: String) {
            cancelledUris.add(uriString)
        }
    }
}
