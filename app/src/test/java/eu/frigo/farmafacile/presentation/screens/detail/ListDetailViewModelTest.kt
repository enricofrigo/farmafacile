package eu.frigo.farmafacile.presentation.screens.detail

import androidx.lifecycle.SavedStateHandle
import eu.frigo.farmafacile.domain.model.DosageSchedule
import eu.frigo.farmafacile.domain.model.MedicineList
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.MedicineListRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class ListDetailViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fixedClock: Clock = Clock.fixed(
        Instant.parse("2026-12-20T09:00:00Z"),
        ZoneOffset.UTC
    )
    private lateinit var listRepository: MedicineListRepository
    private lateinit var userMedicineRepository: UserMedicineRepository
    private lateinit var aifaCatalogRepository: AifaCatalogRepository
    private lateinit var medicalDeviceRepository: MedicalDeviceRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var reminderScheduler: ReminderScheduler
    private lateinit var viewModel: ListDetailViewModel
    private val aifaLastUpdatedFlow = MutableStateFlow<Long?>(null)
    private val devicesLastUpdatedFlow = MutableStateFlow<Long?>(null)

    private val sampleMedicine = UserMedicine(
        id = "med-1",
        listId = "list-1",
        name = "Tachipirina 500",
        quantity = 1,
        dosageSchedule = DosageSchedule(times = listOf("08:00"), isActive = true),
        createdAt = 1000L,
        updatedAt = 1000L
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        listRepository = mockk(relaxed = true)
        userMedicineRepository = mockk(relaxed = true)
        aifaCatalogRepository = mockk(relaxed = true)
        medicalDeviceRepository = mockk(relaxed = true)
        settingsRepository = mockk(relaxed = true)
        reminderScheduler = mockk(relaxed = true)

        coEvery { listRepository.getListById("list-1") } returns MedicineList(id = "list-1", name = "Casa")
        every { userMedicineRepository.getMedicinesByList("list-1") } returns flowOf(listOf(sampleMedicine))
        every { aifaCatalogRepository.getCatalogLastUpdatedTimestamp() } returns aifaLastUpdatedFlow
        every { medicalDeviceRepository.getDevicesLastUpdatedTimestamp() } returns devicesLastUpdatedFlow
        every { settingsRepository.isCatalogBannerDismissed() } returns flowOf(false)
        every { settingsRepository.isPaoRecalculationEnabled() } returns flowOf(true)
        every { settingsRepository.getDefaultPaoDays() } returns flowOf(45)

        viewModel = ListDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "list-1")),
            listRepository = listRepository,
            userMedicineRepository = userMedicineRepository,
            aifaCatalogRepository = aifaCatalogRepository,
            medicalDeviceRepository = medicalDeviceRepository,
            settingsRepository = settingsRepository,
            reminderScheduler = reminderScheduler,
            clock = fixedClock
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `decrementing quantity to zero keeps medicine as out-of-stock without deleting it`() = runTest(testDispatcher) {
        val savedSlot = slot<UserMedicine>()
        coEvery { userMedicineRepository.insertOrUpdateMedicine(capture(savedSlot)) } returns Unit

        viewModel.updateQuantity(sampleMedicine, -1)
        advanceUntilIdle()

        coVerify(exactly = 0) { userMedicineRepository.softDeleteMedicine(any()) }
        coVerify(exactly = 1) { userMedicineRepository.insertOrUpdateMedicine(any()) }
        coVerify(exactly = 1) { reminderScheduler.syncMedicineReminders("med-1") }

        assertEquals(0, savedSlot.captured.quantity)
        assertNotNull(savedSlot.captured.dosageSchedule)
    }

    @Test
    fun `deleteMedicine and undoDeleteMedicine soft-deletes then restores and resyncs reminders`() = runTest(testDispatcher) {
        viewModel.deleteMedicine(sampleMedicine)
        advanceUntilIdle()

        coVerify(exactly = 1) { userMedicineRepository.softDeleteMedicine("med-1") }
        coVerify(exactly = 1) { reminderScheduler.cancelMedicineReminders("med-1") }

        viewModel.undoDeleteMedicine()
        advanceUntilIdle()

        coVerify(exactly = 1) { userMedicineRepository.restoreMedicine("med-1") }
        coVerify(exactly = 1) { reminderScheduler.syncMedicineReminders("med-1") }
    }

    @Test
    fun `resolveLeaflet prioritizes local PDF, accepts only https URLs, prefers AIFA portal with AIC, and encodes external search`() {
        val localPdfMed = sampleMedicine.copy(
            localLeafletPdfPath = "abc123.pdf",
            leafletUrl = "https://api.aifa.gov.it/leaflet.pdf"
        )
        assertEquals(
            LeafletResolution.LocalPdf("abc123.pdf"),
            viewModel.resolveLeaflet(localPdfMed)
        )

        val httpsMed = sampleMedicine.copy(leafletUrl = "https://api.aifa.gov.it/leaflet.pdf")
        assertEquals(
            LeafletResolution.DirectHttps("https://api.aifa.gov.it/leaflet.pdf"),
            viewModel.resolveLeaflet(httpsMed)
        )

        val unsafeHttpWithAic = sampleMedicine.copy(
            leafletUrl = "http://insecure.example.com/a.pdf",
            aic = "000367045"
        )
        assertEquals(
            LeafletResolution.AifaPortal("https://medicinali.aifa.gov.it/", "000367045"),
            viewModel.resolveLeaflet(unsafeHttpWithAic)
        )

        val jsSchemeNoAic = sampleMedicine.copy(
            name = "A&B #1",
            leafletUrl = "javascript:alert(1)",
            aic = null
        )
        val res = viewModel.resolveLeaflet(jsSchemeNoAic) as LeafletResolution.ExternalSearchConfirmation
        assertEquals("A&B #1", res.medicineName)
        assert(res.url.startsWith("https://www.google.com/search?q="))
        assert(!res.url.contains("&B"))
        assert(!res.url.contains("#1"))
    }

    @Test
    fun `openSingleBoxToday splits quantity greater than 1 keeping closed copy intact and moving dosage to opened copy`() =
        runTest(testDispatcher) {
            val twoBoxes = sampleMedicine.copy(
                id = "med-2",
                quantity = 2,
                expiryDate = LocalDate.of(2028, 6, 30),
                serialNumber = "SN-ORIG"
            )
            val closedSlot = slot<UserMedicine>()
            val openedSlot = slot<UserMedicine>()
            coEvery {
                userMedicineRepository.splitAndOpenMedicine(capture(closedSlot), capture(openedSlot))
            } returns Unit

            viewModel.openSingleBoxToday(twoBoxes)
            advanceUntilIdle()

            val closed = closedSlot.captured
            val opened = openedSlot.captured

            assertEquals("med-2", closed.id)
            assertEquals(1, closed.quantity)
            assertNull(closed.openedDate)
            assertNull(closed.paoDays)
            assertEquals("SN-ORIG", closed.serialNumber)
            assertNull(closed.dosageSchedule)

            assertNotEquals("med-2", opened.id)
            assertEquals(1, opened.quantity)
            assertEquals(LocalDate.of(2026, 12, 20), opened.openedDate)
            assertEquals(45, opened.paoDays)
            assertNull(opened.serialNumber)
            assertNotNull(opened.dosageSchedule)

            coVerify(exactly = 1) { reminderScheduler.syncMedicineReminders(closed.id) }
            coVerify(exactly = 1) { reminderScheduler.syncMedicineReminders(opened.id) }
        }

    @Test
    fun `exposes catalog never-downloaded and outdated warning flags inside ListDetailViewModel`() = runTest(testDispatcher) {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        // Initially both timestamps are null -> never downloaded, not outdated
        assertEquals(true, viewModel.uiState.value.isCatalogNeverDownloaded)
        assertEquals(false, viewModel.uiState.value.isCatalogOutdated)

        // Catalog updated 105 days before fixedClock -> outdated warning shown
        aifaLastUpdatedFlow.value = fixedClock.millis() - (105L * 24 * 60 * 60 * 1000)
        advanceUntilIdle()
        assertEquals(false, viewModel.uiState.value.isCatalogNeverDownloaded)
        assertEquals(true, viewModel.uiState.value.isCatalogOutdated)

        // Freshly updated catalog -> no warning
        aifaLastUpdatedFlow.value = fixedClock.millis() - (10L * 24 * 60 * 60 * 1000)
        advanceUntilIdle()
        assertEquals(false, viewModel.uiState.value.isCatalogOutdated)

        viewModel.dismissCatalogBanner()
        advanceUntilIdle()
        coVerify(exactly = 1) { settingsRepository.setCatalogBannerDismissed(true) }

        collectJob.cancel()
    }
}
