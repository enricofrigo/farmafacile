package eu.frigo.farmafacile.presentation.screens.scanner

import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import eu.frigo.farmafacile.core.barcode.PharmaBarcodeClassifier
import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.core.scanner.ImageBarcodeDecoder
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class ScannerViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var aifaRepo: AifaCatalogRepository
    private lateinit var deviceRepo: MedicalDeviceRepository
    private lateinit var userMedicineRepo: UserMedicineRepository
    private lateinit var reminderScheduler: ReminderScheduler
    private lateinit var imageBarcodeDecoder: ImageBarcodeDecoder
    private lateinit var viewModel: ScannerViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        aifaRepo = mockk(relaxed = true)
        deviceRepo = mockk(relaxed = true)
        userMedicineRepo = mockk(relaxed = true)
        reminderScheduler = mockk(relaxed = true)
        imageBarcodeDecoder = mockk(relaxed = true)

        coEvery { aifaRepo.getMedicineByAic(any()) } returns null
        coEvery { deviceRepo.findDeviceByCodeOrGtin(any()) } returns null
        coEvery { deviceRepo.getDeviceByCatalogCode(any()) } returns null
        coEvery { deviceRepo.getDeviceByRdmId(any()) } returns null
        coEvery { userMedicineRepo.findActiveBySerialNumber(any(), any()) } returns null
        coEvery { imageBarcodeDecoder.decodeFromBitmap(any()) } returns emptyList()

        viewModel = ScannerViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "list-1")),
            barcodeAnalyzerFactory = mockk<BarcodeFrameAnalyzerFactory>(relaxed = true),
            imageBarcodeDecoder = imageBarcodeDecoder,
            barcodeClassifier = PharmaBarcodeClassifier(Gs1DataMatrixParser()),
            aifaCatalogRepository = aifaRepo,
            medicalDeviceRepository = deviceRepo,
            userMedicineRepository = userMedicineRepo,
            reminderScheduler = reminderScheduler,
            ioDispatcher = testDispatcher
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `never queries medical device catalog by lot or serial number`() = runTest(testDispatcher) {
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

    @Test
    fun `decodes Italian Code 32 optical stamp to AIC and saves quick Month-Year expiry`() = runTest(testDispatcher) {
        val tachipirina = AifaMedicine(
            aic = "012745028",
            denominazione = "TACHIPIRINA 500 MG",
            descrizione = "20 COMPRESSE",
            principioAttivo = "PARACETAMOLO",
            ditta = "ANGELINI",
            forma = "Compresse",
            codiceAtc = "N02BE01",
            linkBugiardino = null,
            linkRcp = null
        )
        coEvery { aifaRepo.getMedicineByAic("012745028") } returns tachipirina

        viewModel.onBarcodeScanned("A0D4YB4")
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isCode32Scan)
        assertEquals(tachipirina, viewModel.uiState.value.matchedAifaMedicine)
        assertTrue(viewModel.uiState.value.showResultDialog)

        // User selects quick Month/Year expiry (e.g. Oct 2028 -> 2028-10-31)
        val pickedExpiry = LocalDate.of(2028, 10, 31)
        viewModel.onManualExpiryDateChanged(pickedExpiry)
        viewModel.saveMedicine()
        advanceUntilIdle()

        val savedSlot = slot<UserMedicine>()
        coVerify { userMedicineRepo.insertOrUpdateMedicine(capture(savedSlot)) }
        assertEquals("012745028", savedSlot.captured.aic)
        assertEquals(pickedExpiry, savedSlot.captured.expiryDate)
        coVerify { reminderScheduler.syncMedicineReminders(savedSlot.captured.id) }
    }

    @Test
    fun `silently ignores secondary numeric serial barcode on Italian optical stamp`() = runTest(testDispatcher) {
        viewModel.onBarcodeScanned("123456789")
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isScanning)
        assertFalse(viewModel.uiState.value.showResultDialog)
        assertNull(viewModel.uiState.value.scannedBarcodeData)
    }

    @Test
    fun `flags non-blocking duplicate warning when GS1 serial number already exists in list`() = runTest(testDispatcher) {
        coEvery { userMedicineRepo.findActiveBySerialNumber("list-1", "SN999") } returns UserMedicine(
            id = "existing-1",
            listId = "list-1",
            name = "Tachipirina 500",
            serialNumber = "SN999"
        )

        viewModel.onBarcodeScanned("01040123456789011728013110LOT1\u001D21SN999")
        advanceUntilIdle()

        assertEquals("Tachipirina 500", viewModel.uiState.value.duplicateSerialMedicineName)
        assertTrue(viewModel.uiState.value.showResultDialog)
    }

    @Test
    fun `onPhotoSelected merges GS1 DataMatrix and Italian Code 32 found in the same photo`() = runTest(testDispatcher) {
        val mockBitmap = mockk<Bitmap>()
        coEvery { imageBarcodeDecoder.decodeFromBitmap(mockBitmap) } returns listOf(
            "0108032472029724172708091024I1335",
            "XFRGRT"
        )

        viewModel.onPhotoSelected(mockBitmap)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isProcessingPhoto)
        assertTrue(state.showResultDialog)
        assertTrue(state.isCode32Scan)
        assertEquals("987478777", state.scannedBarcodeData?.aic)
        assertEquals("08032472029724", state.scannedBarcodeData?.gtin)
        assertEquals(LocalDate.of(2027, 8, 9), state.scannedBarcodeData?.expirationDate)
        assertEquals("24I1335", state.scannedBarcodeData?.lotNumber)
    }

    @Test
    fun `onPhotoSelected resumes scanning with error message when no barcode is detected`() = runTest(testDispatcher) {
        val mockBitmap = mockk<Bitmap>()
        coEvery { imageBarcodeDecoder.decodeFromBitmap(mockBitmap) } returns emptyList()

        viewModel.onPhotoSelected(mockBitmap)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.isScanning)
        assertFalse(state.isProcessingPhoto)
        assertFalse(state.showResultDialog)
        assertTrue(state.errorMessage?.contains("Nessun DataMatrix") == true)
    }
}
