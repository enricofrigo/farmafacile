package eu.frigo.farmafacile.presentation.screens.addedit

import androidx.lifecycle.SavedStateHandle
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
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
class AddEditMedicineViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fixedClock: Clock = Clock.fixed(
        Instant.ofEpochMilli(9_000_000L),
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
    fun `editing an existing medicine preserves original createdAt and updates updatedAt`() = runTest(testDispatcher) {
        val original = UserMedicine(
            id = "med-42",
            listId = "list-1",
            name = "Tachipirina 500",
            quantity = 2,
            createdAt = 1_234_567L,
            updatedAt = 1_234_567L
        )
        val userMedicineRepo = mockk<UserMedicineRepository>(relaxed = true)
        val reminderScheduler = mockk<ReminderScheduler>(relaxed = true)
        coEvery { userMedicineRepo.getMedicineById("med-42") } returns original

        val savedSlot = slot<UserMedicine>()
        coEvery { userMedicineRepo.insertOrUpdateMedicine(capture(savedSlot)) } returns Unit

        val vm = AddEditMedicineViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "list-1", "medicineId" to "med-42")),
            userMedicineRepository = userMedicineRepo,
            reminderScheduler = reminderScheduler,
            clock = fixedClock
        )
        advanceUntilIdle()

        vm.onNameChanged("Tachipirina 1000")
        vm.save()
        advanceUntilIdle()

        assertEquals("med-42", savedSlot.captured.id)
        assertEquals("Tachipirina 1000", savedSlot.captured.name)
        assertEquals(1_234_567L, savedSlot.captured.createdAt)
        assertEquals(9_000_000L, savedSlot.captured.updatedAt)
        coVerify(exactly = 1) { reminderScheduler.syncMedicineReminders("med-42") }
    }
}
