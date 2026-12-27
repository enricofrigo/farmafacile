package eu.frigo.farmafacile.presentation.screens.settings

import eu.frigo.farmafacile.data.backup.BackupManager
import eu.frigo.farmafacile.domain.model.ThemeMode
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.scheduler.CatalogSyncScheduler
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelOptInTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var aifaRepo: AifaCatalogRepository
    private lateinit var deviceRepo: MedicalDeviceRepository
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var reminderScheduler: ReminderScheduler
    private lateinit var catalogSyncScheduler: CatalogSyncScheduler
    private lateinit var backupManager: BackupManager

    private val autoSyncFlow = MutableStateFlow(false)
    private val aifaLastUpdatedFlow = MutableStateFlow<Long?>(null)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        aifaRepo = mockk(relaxed = true)
        deviceRepo = mockk(relaxed = true)
        settingsRepo = mockk(relaxed = true)
        reminderScheduler = mockk(relaxed = true)
        catalogSyncScheduler = mockk(relaxed = true)
        backupManager = mockk(relaxed = true)

        every { aifaRepo.getCatalogLastUpdatedTimestamp() } returns aifaLastUpdatedFlow
        every { aifaRepo.getCatalogVersion() } returns flowOf(null)
        every { aifaRepo.getCatalogTotalCount() } returns flowOf(0)
        every { deviceRepo.getDevicesLastUpdatedTimestamp() } returns flowOf(null)
        every { deviceRepo.getDevicesVersion() } returns flowOf(null)
        every { deviceRepo.getDevicesTotalCount() } returns flowOf(0)
        every { settingsRepo.getExpiryReminderDays() } returns flowOf(30)
        every { settingsRepo.isCatalogAutoSyncEnabled() } returns autoSyncFlow
        every { settingsRepo.getThemeMode() } returns flowOf(ThemeMode.SYSTEM)
        every { settingsRepo.isDynamicColorEnabled() } returns flowOf(true)
        every { settingsRepo.isPaoRecalculationEnabled() } returns flowOf(true)
        every { settingsRepo.getDefaultPaoDays() } returns flowOf(30)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `auto sync is disabled by default and never-downloaded catalog is not marked outdated`() = runTest {
        val viewModel = SettingsViewModel(aifaRepo, deviceRepo, settingsRepo, reminderScheduler, catalogSyncScheduler, backupManager)
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isCatalogAutoSyncEnabled)
        assertFalse(viewModel.uiState.value.isCatalogOutdated)
        verify(exactly = 0) { catalogSyncScheduler.scheduleQuarterlySync() }
        collectJob.cancel()
    }

    @Test
    fun `enabling and disabling catalog auto sync updates preference and schedules or cancels worker`() = runTest {
        val viewModel = SettingsViewModel(aifaRepo, deviceRepo, settingsRepo, reminderScheduler, catalogSyncScheduler, backupManager)
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.setCatalogAutoSyncEnabled(true)
        advanceUntilIdle()
        coVerify { settingsRepo.setCatalogAutoSyncEnabled(true) }
        verify(exactly = 1) { catalogSyncScheduler.scheduleQuarterlySync() }

        viewModel.setCatalogAutoSyncEnabled(false)
        advanceUntilIdle()
        coVerify { settingsRepo.setCatalogAutoSyncEnabled(false) }
        verify(exactly = 1) { catalogSyncScheduler.cancelQuarterlySync() }
        collectJob.cancel()
    }

    @Test
    fun `catalog previously downloaded more than 100 days ago is marked outdated`() = runTest {
        aifaLastUpdatedFlow.value = System.currentTimeMillis() - (105L * 24 * 60 * 60 * 1000)
        val viewModel = SettingsViewModel(aifaRepo, deviceRepo, settingsRepo, reminderScheduler, catalogSyncScheduler, backupManager)
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isCatalogOutdated)
        collectJob.cancel()
    }

    @Test
    fun `PAO recalculation defaults to true and toggling reconciles reminders`() = runTest {
        val viewModel = SettingsViewModel(aifaRepo, deviceRepo, settingsRepo, reminderScheduler, catalogSyncScheduler, backupManager)
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.paoRecalculationEnabled)
        assertEquals(30, viewModel.uiState.value.defaultPaoDays)

        viewModel.setPaoRecalculationEnabled(false)
        advanceUntilIdle()
        coVerify { settingsRepo.setPaoRecalculationEnabled(false) }
        coVerify(exactly = 1) { reminderScheduler.reconcileAll() }

        viewModel.setDefaultPaoDays(60)
        advanceUntilIdle()
        coVerify { settingsRepo.setDefaultPaoDays(60) }
        collectJob.cancel()
    }
}
