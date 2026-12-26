package eu.frigo.farmafacile.presentation.screens.addedit

import androidx.lifecycle.SavedStateHandle
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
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
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val reminderScheduler = mockk<ReminderScheduler>(relaxed = true)
        every { settingsRepo.isPaoRecalculationEnabled() } returns flowOf(true)
        every { settingsRepo.getDefaultPaoDays() } returns flowOf(30)
        coEvery { userMedicineRepo.getMedicineById("med-42") } returns original

        val savedSlot = slot<UserMedicine>()
        coEvery { userMedicineRepo.insertOrUpdateMedicine(capture(savedSlot)) } returns Unit

        val vm = AddEditMedicineViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "list-1", "medicineId" to "med-42")),
            userMedicineRepository = userMedicineRepo,
            settingsRepository = settingsRepo,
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

    @Test
    fun `markOpenedToday sets PAO and saveAndAddAnotherBox resets lot serial and expiry`() = runTest(testDispatcher) {
        val userMedicineRepo = mockk<UserMedicineRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        val reminderScheduler = mockk<ReminderScheduler>(relaxed = true)
        every { settingsRepo.isPaoRecalculationEnabled() } returns flowOf(true)
        every { settingsRepo.getDefaultPaoDays() } returns flowOf(60)
        val savedSlot = slot<UserMedicine>()
        coEvery { userMedicineRepo.insertOrUpdateMedicine(capture(savedSlot)) } returns Unit

        val vm = AddEditMedicineViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "list-1")),
            userMedicineRepository = userMedicineRepo,
            settingsRepository = settingsRepo,
            reminderScheduler = reminderScheduler,
            clock = fixedClock
        )
        advanceUntilIdle()
        vm.onNameChanged("Collirio Ipromellosa")
        vm.onAicChanged("012745028")
        vm.onExpiryDateChanged(LocalDate.of(2028, 6, 30))
        vm.onLotChanged("LOT-A")
        vm.onSerialChanged("SN-A")
        vm.markOpenedToday()
        assertEquals(60, vm.uiState.value.paoDays)
        vm.onPaoDaysChanged(15)

        vm.saveAndAddAnotherBox()
        advanceUntilIdle()

        assertEquals(LocalDate.of(1970, 1, 1), savedSlot.captured.openedDate)
        assertEquals(15, savedSlot.captured.paoDays)
        // Form stays open for next box, preserving name/AIC/paoDays while clearing lot/serial/expiry/openedDate
        val state = vm.uiState.value
        assertFalse(state.saveSuccess)
        assertNotNull(state.anotherBoxSavedMessage)
        assertEquals("Collirio Ipromellosa", state.name)
        assertEquals("012745028", state.aic)
        assertEquals(15, state.paoDays)
        assertNull(state.expiryDate)
        assertNull(state.openedDate)
        assertEquals("", state.lotNumber)
        assertEquals("", state.serialNumber)
    }

    @Test
    fun `opening existing entry with quantity greater than 1 prompts split dialog and splits on confirm`() =
        runTest(testDispatcher) {
            val original = UserMedicine(
                id = "med-99",
                listId = "list-1",
                name = "Collirio",
                expiryDate = LocalDate.of(2028, 6, 30),
                quantity = 2,
                serialNumber = "SN-99",
                createdAt = 100L,
                updatedAt = 100L
            )
            val userMedicineRepo = mockk<UserMedicineRepository>(relaxed = true)
            val settingsRepo = mockk<SettingsRepository>(relaxed = true)
            val reminderScheduler = mockk<ReminderScheduler>(relaxed = true)
            every { settingsRepo.isPaoRecalculationEnabled() } returns flowOf(true)
            every { settingsRepo.getDefaultPaoDays() } returns flowOf(30)
            coEvery { userMedicineRepo.getMedicineById("med-99") } returns original

            val closedSlot = slot<UserMedicine>()
            val openedSlot = slot<UserMedicine>()
            coEvery {
                userMedicineRepo.splitAndOpenMedicine(capture(closedSlot), capture(openedSlot))
            } returns Unit

            val vm = AddEditMedicineViewModel(
                savedStateHandle = SavedStateHandle(mapOf("listId" to "list-1", "medicineId" to "med-99")),
                userMedicineRepository = userMedicineRepo,
                settingsRepository = settingsRepo,
                reminderScheduler = reminderScheduler,
                clock = fixedClock
            )
            advanceUntilIdle()

            vm.markOpenedToday()
            vm.save()

            assertEquals(true, vm.uiState.value.showSplitConfirmDialog)
            coVerify(exactly = 0) { userMedicineRepo.splitAndOpenMedicine(any(), any()) }

            vm.confirmSplitOpenSingleAndSave()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.showSplitConfirmDialog)
            assertEquals(true, vm.uiState.value.saveSuccess)
            assertEquals(1, closedSlot.captured.quantity)
            assertNull(closedSlot.captured.openedDate)
            assertEquals("SN-99", closedSlot.captured.serialNumber)
            assertEquals(1, openedSlot.captured.quantity)
            assertEquals(LocalDate.of(1970, 1, 1), openedSlot.captured.openedDate)
            assertEquals(30, openedSlot.captured.paoDays)
            assertNull(openedSlot.captured.serialNumber)
            coVerify(exactly = 1) { reminderScheduler.syncMedicineReminders("med-99") }
            coVerify(exactly = 1) { reminderScheduler.syncMedicineReminders(openedSlot.captured.id) }
        }
}
