package eu.frigo.farmafacile.e2e

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.Gson
import eu.frigo.farmafacile.data.local.LocalLeafletStorage
import eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase
import eu.frigo.farmafacile.data.local.user.MedicineListEntity
import eu.frigo.farmafacile.data.notifications.AlarmGateway
import eu.frigo.farmafacile.data.notifications.AlarmKeySpec
import eu.frigo.farmafacile.data.notifications.ReminderCoordinator
import eu.frigo.farmafacile.data.notifications.ScheduledAlarmStore
import eu.frigo.farmafacile.data.repository.DoseLogRepositoryImpl
import eu.frigo.farmafacile.data.repository.MedicineListRepositoryImpl
import eu.frigo.farmafacile.data.repository.UserMedicineRepositoryImpl
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.model.DosageSchedule
import eu.frigo.farmafacile.domain.model.DosageScheduleMode
import eu.frigo.farmafacile.domain.model.DoseStatus
import eu.frigo.farmafacile.domain.model.IntervalAnchorMode
import eu.frigo.farmafacile.domain.model.MedicalDevice
import eu.frigo.farmafacile.domain.model.SyncProgress
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.presentation.screens.detail.LeafletResolution
import eu.frigo.farmafacile.presentation.screens.detail.ListDetailViewModel
import eu.frigo.farmafacile.presentation.screens.dosage.DosageViewModel
import eu.frigo.farmafacile.presentation.screens.dosage.ScheduledDoseItem
import eu.frigo.farmafacile.testing.MutableTestClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant

/**
 * E2E-3: End-to-end flow covering offline PDF leaflet attachment (%PDF- validation) ->
 * EVERY_N_HOURS (FROM_LAST_INTAKE) therapy creation -> DosageViewModel TAKEN action ->
 * quantity auto-decrement -> Room DoseLog persistence -> ReminderCoordinator +8h rescheduling.
 */
@RunWith(AndroidJUnit4::class)
class TherapyAndLeafletE2ETest {

    private lateinit var context: Context
    private lateinit var userDb: MedTrackUserDatabase
    private lateinit var userMedRepo: UserMedicineRepositoryImpl
    private lateinit var listRepo: MedicineListRepositoryImpl
    private lateinit var doseLogRepo: DoseLogRepositoryImpl
    private val testClock = MutableTestClock(Instant.parse("2026-12-21T08:00:00Z"))

    private val scheduledDosages = mutableMapOf<String, String>()
    private val alarmStore = object : ScheduledAlarmStore {
        private var uris = emptySet<String>()
        override suspend fun getScheduledUris(): Set<String> = uris
        override suspend fun saveScheduledUris(uris: Set<String>) { this.uris = uris }
    }
    private val fakeGateway = object : AlarmGateway {
        override fun scheduleExpiryAlarm(medicine: UserMedicine, listName: String, daysBefore: Int, triggerAtMillis: Long): String =
            AlarmKeySpec.expiryUri(medicine.id, daysBefore)

        override fun scheduleDosageAlarm(medicine: UserMedicine, timeStr: String, scheduledTimeIso: String, triggerAtMillis: Long): String {
            val uri = AlarmKeySpec.dosageUri(medicine.id, timeStr)
            scheduledDosages[uri] = scheduledTimeIso
            return uri
        }

        override fun scheduleSnoozeAlarm(medicineId: String, medicineName: String, scheduledTimeIso: String, instructions: String?, triggerAtMillis: Long): String =
            AlarmKeySpec.snoozeUri(medicineId, scheduledTimeIso)

        override fun cancelAlarmByUri(uriString: String) {
            scheduledDosages.remove(uriString)
        }
    }

    private val fakeSettings = object : SettingsRepository {
        override fun getExpiryReminderDays(): Flow<Int> = flowOf(30)
        override suspend fun setExpiryReminderDays(days: Int) = Unit
        override fun hasInitializedDefaultList(): Flow<Boolean> = flowOf(true)
        override suspend fun setDefaultListInitialized(initialized: Boolean) = Unit
        override fun isCatalogAutoSyncEnabled(): Flow<Boolean> = flowOf(false)
        override suspend fun setCatalogAutoSyncEnabled(enabled: Boolean) = Unit
        override fun isCatalogBannerDismissed(): Flow<Boolean> = flowOf(false)
        override suspend fun setCatalogBannerDismissed(dismissed: Boolean) = Unit
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        userDb = Room.inMemoryDatabaseBuilder(context, MedTrackUserDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        userMedRepo = UserMedicineRepositoryImpl(userDb.userMedicineDao(), Gson(), Dispatchers.Unconfined)
        listRepo = MedicineListRepositoryImpl(userDb.medicineListDao(), Dispatchers.Unconfined)
        doseLogRepo = DoseLogRepositoryImpl(userDb.doseLogDao(), testClock, Dispatchers.Unconfined)

        runBlocking<Unit> {
            userDb.medicineListDao().insertOrUpdate(
                MedicineListEntity(
                    id = "home-list",
                    name = "Casa",
                    description = null,
                    isShared = false,
                    driveFileId = null,
                    driveFolderName = null,
                    createdAt = 1000L,
                    updatedAt = 1000L
                )
            )
        }
    }

    @After
    fun tearDown() {
        userDb.close()
    }

    @Test
    fun offlinePdfLeafletAndEveryNHoursDynamicTherapyEndToEnd(): Unit = runBlocking {
        // 1. Attach valid offline PDF leaflet
        val leafletsDir = File(context.filesDir, LocalLeafletStorage.LEAFLETS_DIR_NAME)
        val storedPdfName = LocalLeafletStorage.importPdfToDir(
            ByteArrayInputStream("%PDF-1.7\n%%EOF".toByteArray()),
            leafletsDir
        )
        assertNotNull(LocalLeafletStorage(context).resolveFile(storedPdfName))

        val coordinator = ReminderCoordinator(
            userMedicineRepository = userMedRepo,
            medicineListRepository = listRepo,
            doseLogRepository = doseLogRepo,
            settingsRepository = fakeSettings,
            alarmGateway = fakeGateway,
            alarmStore = alarmStore,
            clock = testClock
        )

        // 2. Save medicine with EVERY_N_HOURS (8h FROM_LAST_INTAKE), auto-decrement, and local PDF
        val abx = UserMedicine(
            id = "med-abx-e2e",
            listId = "home-list",
            name = "Amoxicillina 1g",
            quantity = 12,
            localLeafletPdfPath = storedPdfName,
            dosageSchedule = DosageSchedule(
                isActive = true,
                mode = DosageScheduleMode.EVERY_N_HOURS,
                intervalHours = 8,
                intervalAnchorMode = IntervalAnchorMode.FROM_LAST_INTAKE,
                anchorStartEpochMillis = testClock.millis(),
                decrementQuantityOnTake = true,
                personLabel = "Marco"
            ),
            createdAt = testClock.millis(),
            updatedAt = testClock.millis()
        )
        userMedRepo.insertOrUpdateMedicine(abx)

        // 3. Verify LeafletResolver picks local offline PDF first
        val fakeAifaRepo = object : AifaCatalogRepository {
            override suspend fun getMedicineByAic(aic: String): AifaMedicine? = null
            override suspend fun searchMedicines(query: String, limit: Int): List<AifaMedicine> = emptyList()
            override fun getCatalogLastUpdatedTimestamp(): Flow<Long?> = flowOf(null)
            override fun getCatalogVersion(): Flow<String?> = flowOf(null)
            override fun getCatalogTotalCount(): Flow<Int> = flowOf(0)
            override suspend fun syncCatalog(onProgress: ((SyncProgress) -> Unit)?): Result<Int> = Result.success(0)
            override suspend fun isCatalogOutdated(maxAgeDays: Long): Boolean = false
        }
        val fakeDeviceRepo = object : MedicalDeviceRepository {
            override suspend fun getDeviceByRdmId(rdmId: String): MedicalDevice? = null
            override suspend fun getDeviceByCatalogCode(catalogCode: String): MedicalDevice? = null
            override suspend fun findDeviceByCodeOrGtin(code: String): MedicalDevice? = null
            override suspend fun searchDevices(query: String, limit: Int): List<MedicalDevice> = emptyList()
            override fun getDevicesTotalCount(): Flow<Int> = flowOf(0)
            override fun getDevicesLastUpdatedTimestamp(): Flow<Long?> = flowOf(null)
            override fun getDevicesVersion(): Flow<String?> = flowOf(null)
            override suspend fun syncMedicalDevices(onProgress: ((SyncProgress) -> Unit)?): Result<Int> = Result.success(0)
            override suspend fun isDevicesOutdated(maxAgeDays: Long): Boolean = false
        }
        val detailVm = ListDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "home-list")),
            listRepository = listRepo,
            userMedicineRepository = userMedRepo,
            aifaCatalogRepository = fakeAifaRepo,
            medicalDeviceRepository = fakeDeviceRepo,
            settingsRepository = fakeSettings,
            reminderScheduler = coordinator,
            clock = testClock
        )
        assertEquals(LeafletResolution.LocalPdf(storedPdfName), detailVm.resolveLeaflet(abx))

        // 4. Advance clock to 08:40Z and mark dose TAKEN via DosageViewModel
        testClock.setInstant(Instant.parse("2026-12-21T08:40:00Z"))
        val dosageVm = DosageViewModel(userMedRepo, doseLogRepo, coordinator, testClock)
        dosageVm.markDose(
            ScheduledDoseItem(abx, "08:00", "2026-12-21T08:00", DoseStatus.PENDING),
            DoseStatus.TAKEN
        )

        // Wait for coroutine completion
        val deadline = System.currentTimeMillis() + 3000L
        while (userMedRepo.getMedicineById("med-abx-e2e")?.quantity != 11) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Quantity did not decrement")
            kotlinx.coroutines.delay(25)
        }

        // 5. Verify next alarm is rescheduled dynamically at 08:40 + 8h = 16:40Z!
        val intervalUri = AlarmKeySpec.dosageUri("med-abx-e2e", "interval_8h")
        assertTrue(intervalUri in alarmStore.getScheduledUris())
        assertEquals("2026-12-21T16:40", scheduledDosages[intervalUri])

        // Cleanup test PDF
        LocalLeafletStorage(context).deleteLeaflet(storedPdfName)
    }
}
