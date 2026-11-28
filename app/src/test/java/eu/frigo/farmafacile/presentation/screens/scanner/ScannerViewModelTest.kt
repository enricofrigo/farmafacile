package eu.frigo.farmafacile.presentation.screens.scanner

import androidx.lifecycle.SavedStateHandle
import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import eu.frigo.farmafacile.domain.usecase.ParseGs1BarcodeUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class ScannerViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var aifaRepo: AifaCatalogRepository
    private lateinit var deviceRepo: MedicalDeviceRepository
    private lateinit var userMedicineRepo: UserMedicineRepository
    private lateinit var reminderScheduler: ReminderScheduler
    private lateinit var viewModel: ScannerViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        aifaRepo = mockk(relaxed = true)
        deviceRepo = mockk(relaxed = true)
        userMedicineRepo = mockk(relaxed = true)
        reminderScheduler = mockk(relaxed = true)

        coEvery { aifaRepo.getMedicineByAic(any()) } returns null
        coEvery { deviceRepo.findDeviceByCodeOrGtin(any()) } returns null
        coEvery { deviceRepo.getDeviceByCatalogCode(any()) } returns null
        coEvery { deviceRepo.getDeviceByRdmId(any()) } returns null

        viewModel = ScannerViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "list-1")),
            barcodeAnalyzerFactory = mockk<BarcodeFrameAnalyzerFactory>(relaxed = true),
            parseGs1BarcodeUseCase = ParseGs1BarcodeUseCase(Gs1DataMatrixParser()),
            aifaCatalogRepository = aifaRepo,
            medicalDeviceRepository = deviceRepo,
            userMedicineRepository = userMedicineRepo,
            reminderScheduler = reminderScheduler
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `never queries medical device catalog by lot or serial number`() = runTest(testDispatcher) {
        // GS1 barcode with short lot "A1" and serial "S9"
        val raw = "01040123456789011728013110A1\u001D21S9"
        viewModel.onBarcodeScanned(raw)
        advanceUntilIdle()

        coVerify(exactly = 0) { deviceRepo.getDeviceByCatalogCode("A1") }
        coVerify(exactly = 0) { deviceRepo.getDeviceByCatalogCode("S9") }
        coVerify(exactly = 0) { deviceRepo.findDeviceByCodeOrGtin("A1") }
        coVerify(exactly = 0) { deviceRepo.findDeviceByCodeOrGtin("S9") }
        assertNull(viewModel.uiState.value.matchedMedicalDevice)
    }

    @Test
    fun `falls back to AIFA lookup via Italian GTIN when AI 716 is absent`() = runTest(testDispatcher) {
        val expectedAifa = AifaMedicine(
            aic = "000367045",
            denominazione = "TISANA KELEMATA",
            descrizione = "10 BUSTINE",
            principioAttivo = "SENNA FOGLIA",
            ditta = "KELEMATA",
            forma = "Tisana",
            codiceAtc = "A06AB06",
            linkBugiardino = null,
            linkRcp = null
        )
        coEvery { aifaRepo.getMedicineByAic("000367045") } returns expectedAifa

        val raw = "01080000036704521728013110LOT1"
        viewModel.onBarcodeScanned(raw)
        advanceUntilIdle()

        assertEquals(expectedAifa, viewModel.uiState.value.matchedAifaMedicine)
        assertEquals("TISANA KELEMATA", viewModel.uiState.value.manualName)
    }
}
