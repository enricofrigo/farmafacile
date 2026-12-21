package eu.frigo.farmafacile.presentation.screens.lists

import eu.frigo.farmafacile.domain.model.MedicineList
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.MedicineListRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListsViewModelDefaultListTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var listRepo: MedicineListRepository
    private lateinit var medRepo: UserMedicineRepository
    private lateinit var aifaRepo: AifaCatalogRepository
    private lateinit var deviceRepo: MedicalDeviceRepository
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var reminderScheduler: ReminderScheduler

    private val listsFlow = MutableStateFlow(
        listOf(
            MedicineList(id = "home", name = "Casa"),
            MedicineList(id = "travel", name = "Viaggio")
        )
    )
    private val defaultListIdFlow = MutableStateFlow<String?>(null)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        listRepo = mockk(relaxed = true)
        medRepo = mockk(relaxed = true)
        aifaRepo = mockk(relaxed = true)
        deviceRepo = mockk(relaxed = true)
        settingsRepo = mockk(relaxed = true)
        reminderScheduler = mockk(relaxed = true)

        every { listRepo.getAllLists() } returns listsFlow
        every { medRepo.getAllActiveMedicines() } returns flowOf(emptyList())
        every { aifaRepo.getCatalogTotalCount() } returns flowOf(0)
        every { deviceRepo.getDevicesTotalCount() } returns flowOf(0)
        every { aifaRepo.getCatalogLastUpdatedTimestamp() } returns flowOf(null)
        every { deviceRepo.getDevicesLastUpdatedTimestamp() } returns flowOf(null)
        every { settingsRepo.hasInitializedDefaultList() } returns flowOf(true)
        every { settingsRepo.isCatalogBannerDismissed() } returns flowOf(false)
        every { settingsRepo.getDefaultListId() } returns defaultListIdFlow
        coEvery { settingsRepo.setDefaultListId(any()) } answers {
            defaultListIdFlow.value = firstArg()
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `emits autoOpenListId only once when configured default list exists`() = runTest {
        defaultListIdFlow.value = "home"
        val vm = ListsViewModel(listRepo, medRepo, aifaRepo, deviceRepo, settingsRepo, reminderScheduler)
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        assertEquals("home", vm.uiState.value.defaultListId)
        assertEquals("home", vm.uiState.value.autoOpenListId)

        vm.consumeAutoOpenList()
        advanceUntilIdle()
        assertNull(vm.uiState.value.autoOpenListId)

        // Subsequent emission does NOT re-trigger auto-open
        listsFlow.value = listsFlow.value + MedicineList(id = "office", name = "Ufficio")
        advanceUntilIdle()
        assertNull(vm.uiState.value.autoOpenListId)
        collectJob.cancel()
    }

    @Test
    fun `does not auto-open when default list id does not exist`() = runTest {
        defaultListIdFlow.value = "deleted-id"
        val vm = ListsViewModel(listRepo, medRepo, aifaRepo, deviceRepo, settingsRepo, reminderScheduler)
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        assertNull(vm.uiState.value.autoOpenListId)
        collectJob.cancel()
    }

    @Test
    fun `toggleDefaultList sets and clears default list`() = runTest {
        val vm = ListsViewModel(listRepo, medRepo, aifaRepo, deviceRepo, settingsRepo, reminderScheduler)
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.toggleDefaultList("travel")
        advanceUntilIdle()
        assertEquals("travel", defaultListIdFlow.value)

        vm.toggleDefaultList("travel")
        advanceUntilIdle()
        assertNull(defaultListIdFlow.value)
        collectJob.cancel()
    }

    @Test
    fun `deleting the default list clears defaultListId preference`() = runTest {
        defaultListIdFlow.value = "home"
        val vm = ListsViewModel(listRepo, medRepo, aifaRepo, deviceRepo, settingsRepo, reminderScheduler)
        val collectJob = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.requestDeleteList(MedicineList(id = "home", name = "Casa"))
        vm.confirmDeleteList()
        advanceUntilIdle()

        coVerify { settingsRepo.setDefaultListId(null) }
        coVerify { listRepo.deleteList("home") }
        collectJob.cancel()
    }
}
