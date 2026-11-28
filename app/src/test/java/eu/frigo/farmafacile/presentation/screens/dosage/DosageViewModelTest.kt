package eu.frigo.farmafacile.presentation.screens.dosage

import app.cash.turbine.test
import eu.frigo.farmafacile.domain.model.DosageSchedule
import eu.frigo.farmafacile.domain.model.DoseLog
import eu.frigo.farmafacile.domain.model.DoseStatus
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.DoseLogRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class DosageViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fixedClock: Clock = Clock.fixed(
        Instant.parse("2026-11-27T09:00:00Z"),
        ZoneOffset.UTC
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `notification ISO log matches scheduled dose and updates takenCount`() = runTest(testDispatcher) {
        val med = UserMedicine(
            id = "med-1",
            listId = "list-1",
            name = "Tachipirina",
            dosageSchedule = DosageSchedule(times = listOf("08:00", "20:00"), isActive = true),
            createdAt = 1000L,
            updatedAt = 1000L
        )
        // Log written by DoseActionReceiver using canonical ISO format with 'T'
        val notificationLog = DoseLog(
            id = "log-1",
            medicineId = "med-1",
            medicineName = "Tachipirina",
            scheduledTime = "2026-11-27T08:00",
            actionTime = 1700000000L,
            status = DoseStatus.TAKEN,
            createdAt = 1700000000L
        )

        val userMedicineRepo = mockk<UserMedicineRepository>()
        val doseLogRepo = mockk<DoseLogRepository>()
        every { userMedicineRepo.getAllActiveMedicines() } returns flowOf(listOf(med))
        every { doseLogRepo.getLogsForDate("2026-11-27") } returns flowOf(listOf(notificationLog))

        val viewModel = DosageViewModel(userMedicineRepo, doseLogRepo, fixedClock)

        viewModel.uiState.test {
            // Initial empty state from stateIn
            var state = awaitItem()
            if (state.totalCount == 0) {
                state = awaitItem()
            }
            assertEquals(2, state.totalCount)
            assertEquals(1, state.takenCount)
            assertEquals("2026-11-27T08:00", state.scheduledDoses[0].scheduledDateTime)
            assertEquals(DoseStatus.TAKEN, state.scheduledDoses[0].status)
            assertEquals("2026-11-27T20:00", state.scheduledDoses[1].scheduledDateTime)
            assertEquals(DoseStatus.PENDING, state.scheduledDoses[1].status)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
