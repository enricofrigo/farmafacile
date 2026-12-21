package eu.frigo.farmafacile.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import eu.frigo.farmafacile.data.local.user.DoseLogEntity
import eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase
import eu.frigo.farmafacile.data.local.user.MedicineListEntity
import eu.frigo.farmafacile.data.local.user.UserMedicineEntity
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupManagerIntegrationTest {

    private lateinit var context: Context
    private lateinit var db: MedTrackUserDatabase
    private lateinit var reminderScheduler: ReminderScheduler
    private lateinit var backupManager: BackupManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MedTrackUserDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        reminderScheduler = mockk(relaxed = true)
        backupManager = BackupManager(
            context = context,
            userDatabase = db,
            reminderScheduler = reminderScheduler,
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `export then wipe then import restores all data atomically and reconciles reminders`() = runTest {
        db.medicineListDao().insertOrUpdate(
            MedicineListEntity("home", "Casa", "Armadietto", false, null, null, 100L, 100L)
        )
        db.userMedicineDao().insertOrUpdate(
            UserMedicineEntity(
                id = "m1",
                listId = "home",
                name = "Plasil",
                activeIngredient = "Metoclopramide",
                aic = "020766022",
                expiryDate = "2027-09-30",
                openedDate = "2026-12-01",
                paoDays = 60,
                lotNumber = "L77",
                serialNumber = "S88",
                quantity = 5,
                notes = "Nota test",
                leafletUrl = "https://medicinali.aifa.gov.it/",
                localLeafletPdfPath = "leaflet.pdf",
                dosageScheduleJson = """{"times":["08:00"],"isActive":true}""",
                isManualEntry = false,
                isDeleted = false,
                createdAt = 100L,
                updatedAt = 200L
            )
        )
        db.doseLogDao().insertLog(
            DoseLogEntity("d1", "m1", "Plasil", "2026-12-21T08:00", 123456L, "TAKEN", 123456L)
        )

        val json = backupManager.exportToJson()

        // Wipe DB completely
        db.doseLogDao().clearAll()
        db.userMedicineDao().clearAll()
        db.medicineListDao().clearAll()
        assertEquals(0, db.medicineListDao().getAllListsSync().size)

        val summary = backupManager.importFromJson(json).getOrThrow()
        assertEquals(1, summary.listCount)
        assertEquals(1, summary.medicineCount)
        assertEquals(1, summary.doseLogCount)

        val restoredMed = db.userMedicineDao().getById("m1")!!
        assertEquals("Plasil", restoredMed.name)
        assertEquals("2026-12-01", restoredMed.openedDate)
        assertEquals(60, restoredMed.paoDays)
        assertEquals("leaflet.pdf", restoredMed.localLeafletPdfPath)
        assertEquals("""{"times":["08:00"],"isActive":true}""", restoredMed.dosageScheduleJson)

        assertEquals(1, db.doseLogDao().getAllLogsSync().size)
        coVerify(exactly = 1) { reminderScheduler.reconcileAll() }
    }

    @Test
    fun `invalid JSON leaves existing database completely untouched`() = runTest {
        db.medicineListDao().insertOrUpdate(
            MedicineListEntity("home", "Casa", null, false, null, null, 100L, 100L)
        )

        val result = backupManager.importFromJson("{broken")
        assertTrue(result.isFailure)
        assertEquals(1, db.medicineListDao().getAllListsSync().size)
        coVerify(exactly = 0) { reminderScheduler.reconcileAll() }
    }
}
