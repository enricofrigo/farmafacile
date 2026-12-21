package eu.frigo.farmafacile.e2e

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import eu.frigo.farmafacile.data.backup.BackupManager
import eu.frigo.farmafacile.data.local.user.DoseLogEntity
import eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase
import eu.frigo.farmafacile.data.local.user.MedicineListEntity
import eu.frigo.farmafacile.data.local.user.UserMedicineEntity
import eu.frigo.farmafacile.domain.model.ThemeMode
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.scheduler.CatalogSyncScheduler
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import eu.frigo.farmafacile.presentation.screens.settings.SettingsViewModel
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * E2E-5: Disaster Recovery via local JSON Backup/Restore driven through [SettingsViewModel].
 * Creates 2 lists, 3 medicines (1 with PAO, 1 with dosage schedule, 1 finished), and 2 dose logs,
 * exports to a local file URI, wipes the DB, imports back, and verifies 100% state recovery.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupRestoreDisasterRecoveryE2ETest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var context: Context
    private lateinit var db: MedTrackUserDatabase
    private lateinit var reminderScheduler: ReminderScheduler
    private lateinit var settingsViewModel: SettingsViewModel
    private lateinit var backupFile: File

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MedTrackUserDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        reminderScheduler = mockk(relaxed = true)

        val aifaRepo = mockk<AifaCatalogRepository>(relaxed = true)
        val deviceRepo = mockk<MedicalDeviceRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val catalogSyncScheduler = mockk<CatalogSyncScheduler>(relaxed = true)

        every { aifaRepo.getCatalogLastUpdatedTimestamp() } returns flowOf(null)
        every { aifaRepo.getCatalogTotalCount() } returns flowOf(0)
        every { deviceRepo.getDevicesLastUpdatedTimestamp() } returns flowOf(null)
        every { deviceRepo.getDevicesTotalCount() } returns flowOf(0)
        every { settingsRepo.getExpiryReminderDays() } returns flowOf(30)
        every { settingsRepo.isCatalogAutoSyncEnabled() } returns flowOf(false)
        every { settingsRepo.getThemeMode() } returns flowOf(ThemeMode.SYSTEM)
        every { settingsRepo.isDynamicColorEnabled() } returns flowOf(true)

        val backupManager = BackupManager(
            context = context,
            userDatabase = db,
            reminderScheduler = reminderScheduler,
            ioDispatcher = Dispatchers.Unconfined
        )

        settingsViewModel = SettingsViewModel(
            aifaCatalogRepository = aifaRepo,
            medicalDeviceRepository = deviceRepo,
            settingsRepository = settingsRepo,
            reminderScheduler = reminderScheduler,
            catalogSyncScheduler = catalogSyncScheduler,
            backupManager = backupManager
        )

        backupFile = File(context.cacheDir, "e2e_backup_${System.currentTimeMillis()}.json")
    }

    @After
    fun tearDown() {
        if (backupFile.exists()) backupFile.delete()
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `full export, wipe, and import restores 2 lists, 3 medicines, and 2 dose logs`() = runTest(testDispatcher) {
        // Seed 2 lists
        db.medicineListDao().insertOrUpdateBatch(
            listOf(
                MedicineListEntity("home", "Casa", null, false, null, null, 1L, 1L),
                MedicineListEntity("travel", "Viaggio", "Borsone", false, null, null, 2L, 2L)
            )
        )
        // Seed 3 medicines: PAO, Therapy, Finished (quantity = 0)
        db.userMedicineDao().insertOrUpdateBatch(
            listOf(
                UserMedicineEntity(
                    id = "m-pao", listId = "home", name = "GrinTuss Sciroppo", activeIngredient = "Aboca",
                    aic = "927091227", expiryDate = "2028-01-22", openedDate = "2026-12-10", paoDays = 90,
                    lotNumber = "25G2444", serialNumber = null, quantity = 1, notes = "Aperto",
                    leafletUrl = null, localLeafletPdfPath = null, dosageScheduleJson = null,
                    isManualEntry = false, isDeleted = false, createdAt = 1L, updatedAt = 1L
                ),
                UserMedicineEntity(
                    id = "m-therapy", listId = "home", name = "Plasil", activeIngredient = "Metoclopramide",
                    aic = "020766022", expiryDate = "2027-06-30", openedDate = null, paoDays = null,
                    lotNumber = "L1", serialNumber = "S1", quantity = 10, notes = null,
                    leafletUrl = "https://medicinali.aifa.gov.it/", localLeafletPdfPath = null,
                    dosageScheduleJson = """{"times":["08:00","20:00"],"isActive":true}""",
                    isManualEntry = false, isDeleted = false, createdAt = 2L, updatedAt = 2L
                ),
                UserMedicineEntity(
                    id = "m-empty", listId = "travel", name = "Lasonil", activeIngredient = "Ibuprofene",
                    aic = "042154017", expiryDate = "2027-12-31", openedDate = null, paoDays = null,
                    lotNumber = null, serialNumber = null, quantity = 0, notes = "Da ricomprare",
                    leafletUrl = null, localLeafletPdfPath = null, dosageScheduleJson = null,
                    isManualEntry = false, isDeleted = false, createdAt = 3L, updatedAt = 3L
                )
            )
        )
        // Seed 2 dose logs
        db.doseLogDao().insertLogsBatch(
            listOf(
                DoseLogEntity("log-1", "m-therapy", "Plasil", "2026-12-21T08:00", 1000L, "TAKEN", 1000L),
                DoseLogEntity("log-2", "m-therapy", "Plasil", "2026-12-21T20:00", 2000L, "SKIPPED", 2000L)
            )
        )

        val backupUri = Uri.fromFile(backupFile)

        // 1. Export via SettingsViewModel
        settingsViewModel.exportBackup(backupUri)
        advanceUntilIdle()
        assertTrue(backupFile.exists() && backupFile.length() > 0)

        // 2. Simulate total data loss
        db.doseLogDao().clearAll()
        db.userMedicineDao().clearAll()
        db.medicineListDao().clearAll()
        assertEquals(0, db.medicineListDao().getAllListsSync().size)
        assertEquals(0, db.userMedicineDao().getAllMedicinesSync().size)
        assertEquals(0, db.doseLogDao().getAllLogsSync().size)

        // 3. Restore via SettingsViewModel
        settingsViewModel.importBackup(backupUri)
        advanceUntilIdle()

        // 4. Verify complete restoration
        assertEquals(2, db.medicineListDao().getAllListsSync().size)
        assertEquals(3, db.userMedicineDao().getAllMedicinesSync().size)
        assertEquals(2, db.doseLogDao().getAllLogsSync().size)

        val pao = db.userMedicineDao().getById("m-pao")
        assertNotNull(pao)
        assertEquals("2026-12-10", pao!!.openedDate)
        assertEquals(90, pao.paoDays)

        val finished = db.userMedicineDao().getById("m-empty")
        assertNotNull(finished)
        assertEquals(0, finished!!.quantity)

        coVerify(exactly = 1) { reminderScheduler.reconcileAll() }
    }
}
