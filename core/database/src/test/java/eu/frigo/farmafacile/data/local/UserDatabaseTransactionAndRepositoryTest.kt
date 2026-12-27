package eu.frigo.farmafacile.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.gson.Gson
import eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase
import eu.frigo.farmafacile.data.local.user.RoomUserDatabaseTransactionRunner
import eu.frigo.farmafacile.data.repository.DoseLogRepositoryImpl
import eu.frigo.farmafacile.data.repository.MedicineListRepositoryImpl
import eu.frigo.farmafacile.data.repository.UserMedicineRepositoryImpl
import eu.frigo.farmafacile.domain.model.DoseStatus
import eu.frigo.farmafacile.domain.model.MedicineList
import eu.frigo.farmafacile.domain.model.UserMedicine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UserDatabaseTransactionAndRepositoryTest {

    private lateinit var db: MedTrackUserDatabase
    private lateinit var transactionRunner: RoomUserDatabaseTransactionRunner
    private lateinit var listRepository: MedicineListRepositoryImpl
    private lateinit var medicineRepository: UserMedicineRepositoryImpl
    private lateinit var doseLogRepository: DoseLogRepositoryImpl

    private val fixedClock = Clock.fixed(Instant.parse("2026-12-27T08:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, MedTrackUserDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        transactionRunner = RoomUserDatabaseTransactionRunner(db)
        listRepository = MedicineListRepositoryImpl(db.medicineListDao(), Dispatchers.Unconfined)
        medicineRepository = UserMedicineRepositoryImpl(db.userMedicineDao(), Gson(), Dispatchers.Unconfined)
        doseLogRepository = DoseLogRepositoryImpl(db.doseLogDao(), fixedClock, Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `transaction runner rolls back atomically on failure`() = runTest {
        val list = MedicineList(id = "list-1", name = "Casa")
        listRepository.insertOrUpdateList(list)

        val failed = runCatching {
            transactionRunner.runInTransaction {
                medicineRepository.insertOrUpdateMedicine(
                    UserMedicine(
                        id = "med-rollback",
                        listId = "list-1",
                        name = "Tachipirina",
                        expiryDate = LocalDate.of(2027, 6, 30)
                    )
                )
                error("Simulated transaction failure")
            }
        }

        assertTrue(failed.isFailure)
        assertTrue(medicineRepository.getMedicinesByList("list-1").first().isEmpty())
    }

    @Test
    fun `user repositories persist lists, medicines, and normalized dose logs`() = runTest {
        listRepository.insertOrUpdateList(MedicineList(id = "list-1", name = "Casa"))
        medicineRepository.insertOrUpdateMedicine(
            UserMedicine(
                id = "med-1",
                listId = "list-1",
                name = "Aspirina",
                aic = "000527034",
                expiryDate = LocalDate.of(2027, 1, 31),
                quantity = 2
            )
        )
        doseLogRepository.logDose(
            medicineId = "med-1",
            medicineName = "Aspirina",
            scheduledTime = "2026-12-27 08:00:00",
            status = DoseStatus.TAKEN
        )

        // Updating parent list must preserve child medicines (@Upsert, no CASCADE wipe)
        listRepository.insertOrUpdateList(MedicineList(id = "list-1", name = "Casa Principale", isShared = true))

        val lists = listRepository.getAllLists().first()
        assertEquals(1, lists.size)
        assertEquals("Casa Principale", lists.first().name)
        assertTrue(lists.first().isShared)

        val meds = medicineRepository.getMedicinesByList("list-1").first()
        assertEquals(1, meds.size)
        assertEquals("Aspirina", meds.first().name)

        val logs = doseLogRepository.getLogsForToday().first()
        assertEquals(1, logs.size)
        assertEquals("2026-12-27T08:00", logs.first().scheduledTime)
        assertEquals(DoseStatus.TAKEN, logs.first().status)
    }
}
