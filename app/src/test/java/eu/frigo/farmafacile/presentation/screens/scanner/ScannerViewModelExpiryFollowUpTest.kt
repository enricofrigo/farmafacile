package eu.frigo.farmafacile.presentation.screens.scanner

import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import eu.frigo.farmafacile.core.barcode.PharmaBarcodeClassifier
import eu.frigo.farmafacile.core.expiry.ExpiryTextParser
import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.core.scanner.ImageBarcodeDecoder
import eu.frigo.farmafacile.core.scanner.ImageTextRecognizer
import eu.frigo.farmafacile.core.scanner.TextOcrFrameAnalyzerFactory
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import eu.frigo.farmafacile.presentation.navigation.Screen
import io.mockk.coEvery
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class ScannerViewModelExpiryFollowUpTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var aifaRepo: AifaCatalogRepository
    private lateinit var imageBarcodeDecoder: ImageBarcodeDecoder
    private lateinit var imageTextRecognizer: ImageTextRecognizer
    private lateinit var vm: ScannerViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        aifaRepo = mockk(relaxed = true)
        imageBarcodeDecoder = mockk(relaxed = true)
        imageTextRecognizer = mockk(relaxed = true)
        coEvery { imageBarcodeDecoder.decodeFromBitmap(any()) } returns emptyList()
        coEvery { imageTextRecognizer.recognizeText(any()) } returns ""
        vm = createViewModel(mode = Screen.Scanner.MODE_PRODUCT)
    }

    private fun createViewModel(mode: String): ScannerViewModel = ScannerViewModel(
        savedStateHandle = SavedStateHandle(mapOf("listId" to "home", "mode" to mode)),
        barcodeAnalyzerFactory = mockk<BarcodeFrameAnalyzerFactory>(relaxed = true),
        textOcrAnalyzerFactory = mockk<TextOcrFrameAnalyzerFactory>(relaxed = true),
        imageBarcodeDecoder = imageBarcodeDecoder,
        imageTextRecognizer = imageTextRecognizer,
        barcodeClassifier = PharmaBarcodeClassifier(Gs1DataMatrixParser()),
        expiryTextParser = ExpiryTextParser(),
        aifaCatalogRepository = aifaRepo,
        medicalDeviceRepository = mockk<MedicalDeviceRepository>(relaxed = true),
        userMedicineRepository = mockk<UserMedicineRepository>(relaxed = true),
        reminderScheduler = mockk<ReminderScheduler>(relaxed = true),
        ioDispatcher = Dispatchers.Unconfined
    )

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `follow-up DataMatrix scan merges expiry and lot while keeping matched AIFA medicine`() = runTest(testDispatcher) {
        val lasonil = AifaMedicine(
            aic = "042154017",
            denominazione = "LASONIL ANTIDOLORE",
            descrizione = "10% GEL 50G",
            principioAttivo = "IBUPROFENE SALE DI LISINA",
            ditta = "BAYER",
            forma = "Gel",
            codiceAtc = "M02AA13",
            linkBugiardino = null,
            linkRcp = null,
            statoAmministrativo = "Autorizzata",
            fornitura = "OTC"
        )
        coEvery { aifaRepo.getMedicineByAic("042154017") } returns lasonil

        // 1. Scan Code 32 (no expiry date)
        vm.onBarcodeScanned("A186G11")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.showResultDialog)
        assertEquals("LASONIL ANTIDOLORE", vm.uiState.value.matchedAifaMedicine?.denominazione)
        assertEquals(null, vm.uiState.value.scannedBarcodeData?.expirationDate)

        // 2. Request follow-up expiry scan
        vm.startExpiryFollowUpScan()
        assertTrue(vm.uiState.value.isWaitingForExpiryScan)
        assertTrue(vm.uiState.value.isScanning)
        assertFalse(vm.uiState.value.showResultDialog)

        // 3. Scan GS1 DataMatrix on side flap -> merges expiry/lot/gtin into existing product
        vm.onBarcodeScanned("]d20108032472037941172801221025G2444")
        advanceUntilIdle()

        val finalState = vm.uiState.value
        assertFalse(finalState.isWaitingForExpiryScan)
        assertTrue(finalState.showResultDialog)
        assertNotNull(finalState.matchedAifaMedicine)
        assertEquals("LASONIL ANTIDOLORE", finalState.matchedAifaMedicine?.denominazione)
        assertEquals("042154017", finalState.scannedBarcodeData?.aic)
        assertEquals(LocalDate.of(2028, 1, 22), finalState.scannedBarcodeData?.expirationDate)
        assertEquals("25G2444", finalState.scannedBarcodeData?.lotNumber)
    }

    @Test
    fun `cancelling follow-up scan restores dialog with matched product intact`() = runTest(testDispatcher) {
        vm.onBarcodeScanned("A186G11")
        advanceUntilIdle()

        vm.startExpiryFollowUpScan()
        assertTrue(vm.uiState.value.isWaitingForExpiryScan)

        vm.cancelExpiryFollowUpScan()
        assertFalse(vm.uiState.value.isWaitingForExpiryScan)
        assertTrue(vm.uiState.value.showResultDialog)
        assertEquals("042154017", vm.uiState.value.scannedBarcodeData?.aic)
    }

    @Test
    fun `follow-up OCR text scan confirms embossed SCAD date after 2 consistent frames`() = runTest(testDispatcher) {
        val refDate = LocalDate.of(2026, 12, 27)
        vm.onBarcodeScanned("A186G11")
        advanceUntilIdle()

        vm.startExpiryFollowUpScan()
        assertTrue(vm.uiState.value.isWaitingForExpiryScan)

        // Frame 1: surfaces live preview chip without prematurely closing camera
        vm.onTextOcrScanned("LOT 25G2444\nSCAD 05/2028", refDate)
        assertTrue(vm.uiState.value.isWaitingForExpiryScan)
        assertEquals(LocalDate.of(2028, 5, 31), vm.uiState.value.liveExpiryCandidate?.expiryDate)

        // Frame 2: agrees -> auto-confirms and returns to dialog with OCR badge + prefilled picker
        vm.onTextOcrScanned("SCAD 05/2028", refDate)
        val state = vm.uiState.value
        assertFalse(state.isWaitingForExpiryScan)
        assertTrue(state.showResultDialog)
        assertEquals(LocalDate.of(2028, 5, 31), state.manualExpiryDate)
        assertEquals("SCAD 05/2028", state.ocrMatchedExpiryText)
        assertEquals("042154017", state.scannedBarcodeData?.aic)
    }

    @Test
    fun `follow-up OCR text scan can be confirmed immediately via live chip tap`() = runTest(testDispatcher) {
        val refDate = LocalDate.of(2026, 12, 27)
        vm.onBarcodeScanned("A186G11")
        advanceUntilIdle()

        vm.startExpiryFollowUpScan(ExpiryScanSource.TEXT_OCR)
        vm.onTextOcrScanned("SCAD. 2029/03", refDate)
        assertNotNull(vm.uiState.value.liveExpiryCandidate)

        vm.confirmLiveExpiryCandidate()
        val state = vm.uiState.value
        assertFalse(state.isWaitingForExpiryScan)
        assertTrue(state.showResultDialog)
        assertEquals(LocalDate.of(2029, 3, 31), state.manualExpiryDate)
    }

    @Test
    fun `expiry-only mode captures embossed SCAD date from OCR or photo for AddEdit caller`() = runTest(testDispatcher) {
        val expiryVm = createViewModel(mode = Screen.Scanner.MODE_EXPIRY_ONLY)
        assertTrue(expiryVm.uiState.value.isExpiryOnlyMode)
        assertTrue(expiryVm.uiState.value.isExpiryCaptureActive)

        val mockBitmap = mockk<Bitmap>()
        coEvery { imageBarcodeDecoder.decodeFromBitmap(mockBitmap) } returns emptyList()
        coEvery { imageTextRecognizer.recognizeText(mockBitmap) } returns "SCAD 2028/11"

        expiryVm.onPhotoSelected(mockBitmap)
        advanceUntilIdle()

        assertEquals(LocalDate.of(2028, 11, 30), expiryVm.uiState.value.capturedExpiryForCaller)
        assertFalse(expiryVm.uiState.value.isScanning)
    }

    @Test
    fun `TEXT_OCR source ignores barcodes and DATAMATRIX source ignores OCR text`() = runTest(testDispatcher) {
        val refDate = LocalDate.of(2026, 12, 27)
        val expiryVm = createViewModel(mode = Screen.Scanner.MODE_EXPIRY_ONLY)

        expiryVm.setExpiryScanSource(ExpiryScanSource.TEXT_OCR)
        expiryVm.onBarcodeScanned("]d20108032472037941172801221025G2444")
        assertEquals(null, expiryVm.uiState.value.capturedExpiryForCaller)

        expiryVm.setExpiryScanSource(ExpiryScanSource.DATAMATRIX)
        expiryVm.onTextOcrScanned("SCAD 05/2028", refDate)
        expiryVm.onTextOcrScanned("SCAD 05/2028", refDate)
        assertEquals(null, expiryVm.uiState.value.capturedExpiryForCaller)
        assertEquals(null, expiryVm.uiState.value.liveExpiryCandidate)
    }

    @Test
    fun `rescanning expiry via OCR overrides an earlier DataMatrix expiry date and persists the new date`() =
        runTest(testDispatcher) {
            val userMedRepo = mockk<UserMedicineRepository>(relaxed = true)
            val lasonil = AifaMedicine(
                aic = "042154017",
                denominazione = "LASONIL ANTIDOLORE",
                descrizione = "10% GEL 50G",
                principioAttivo = "IBUPROFENE SALE DI LISINA",
                ditta = "BAYER",
                forma = "Gel",
                codiceAtc = "M02AA13",
                linkBugiardino = null,
                linkRcp = null
            )
            coEvery { aifaRepo.getMedicineByAic("042154017") } returns lasonil
            val customVm = ScannerViewModel(
                savedStateHandle = SavedStateHandle(mapOf("listId" to "home", "mode" to Screen.Scanner.MODE_PRODUCT)),
                barcodeAnalyzerFactory = mockk<BarcodeFrameAnalyzerFactory>(relaxed = true),
                textOcrAnalyzerFactory = mockk<TextOcrFrameAnalyzerFactory>(relaxed = true),
                imageBarcodeDecoder = imageBarcodeDecoder,
                imageTextRecognizer = imageTextRecognizer,
                barcodeClassifier = PharmaBarcodeClassifier(Gs1DataMatrixParser()),
                expiryTextParser = ExpiryTextParser(),
                aifaCatalogRepository = aifaRepo,
                medicalDeviceRepository = mockk<MedicalDeviceRepository>(relaxed = true),
                userMedicineRepository = userMedRepo,
                reminderScheduler = mockk<ReminderScheduler>(relaxed = true),
                ioDispatcher = Dispatchers.Unconfined
            )

            // 1. Initial GS1 DataMatrix with expiry 2028-01-22
            customVm.onBarcodeScanned("]d20108032472037941172801221025G2444\u001D716042154017")
            advanceUntilIdle()
            assertEquals(LocalDate.of(2028, 1, 22), customVm.uiState.value.manualExpiryDate)

            // 2. User re-scans expiry via OCR -> reads 09/2029 (2029-09-30)
            val refDate = LocalDate.of(2026, 12, 27)
            customVm.startExpiryFollowUpScan()
            customVm.onTextOcrScanned("SCAD 09/2029", refDate)
            customVm.onTextOcrScanned("SCAD 09/2029", refDate)

            assertTrue(customVm.uiState.value.showResultDialog)
            assertEquals(LocalDate.of(2029, 9, 30), customVm.uiState.value.manualExpiryDate)

            // 3. Save must persist the re-scanned expiry (2029-09-30), NOT the old DataMatrix date
            customVm.saveMedicine()
            advanceUntilIdle()

            val savedSlot = io.mockk.slot<eu.frigo.farmafacile.domain.model.UserMedicine>()
            io.mockk.coVerify { userMedRepo.insertOrUpdateMedicine(capture(savedSlot)) }
            assertEquals(LocalDate.of(2029, 9, 30), savedSlot.captured.expiryDate)
        }
}
