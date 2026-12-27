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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
    private lateinit var imageTextRecognizer: ImageTextRecognizer
    private lateinit var viewModel: ScannerViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        aifaRepo = mockk(relaxed = true)
        deviceRepo = mockk(relaxed = true)
        userMedicineRepo = mockk(relaxed = true)
        reminderScheduler = mockk(relaxed = true)
        imageBarcodeDecoder = mockk(relaxed = true)
        imageTextRecognizer = mockk(relaxed = true)

        coEvery { aifaRepo.getMedicineByAic(any()) } returns null
        coEvery { deviceRepo.findDeviceByCodeOrGtin(any()) } returns null
        coEvery { deviceRepo.getDeviceByCatalogCode(any()) } returns null
        coEvery { deviceRepo.getDeviceByRdmId(any()) } returns null
        coEvery { userMedicineRepo.findActiveBySerialNumber(any(), any()) } returns null
        coEvery { imageBarcodeDecoder.decodeFromBitmap(any()) } returns emptyList()
        coEvery { imageTextRecognizer.recognizeText(any()) } returns ""

        viewModel = ScannerViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "list-1")),
            barcodeAnalyzerFactory = mockk<BarcodeFrameAnalyzerFactory>(relaxed = true),
            textOcrAnalyzerFactory = mockk<TextOcrFrameAnalyzerFactory>(relaxed = true),
            imageBarcodeDecoder = imageBarcodeDecoder,
            imageTextRecognizer = imageTextRecognizer,
            barcodeClassifier = PharmaBarcodeClassifier(Gs1DataMatrixParser()),
            expiryTextParser = ExpiryTextParser(),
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

    @Test
    fun `scans IPZS optical stamp DataMatrix (Dulcolax starting with 01 and Buscopan starting with 00) and finds AIFA medicine`() =
        runTest(testDispatcher) {
            val dulcolax = AifaMedicine(
                aic = "008997064",
                denominazione = "DULCOLAX",
                descrizione = "<5 MG COMPRESSE RIVESTITE> 40 COMPRESSE RIVESTITE",
                principioAttivo = "BISACODILE",
                ditta = "OPELLA HEALTHCARE ITALY S.R.L.",
                forma = "Compresse rivestite",
                codiceAtc = "A06AB02",
                linkBugiardino = null,
                linkRcp = null
            )
            coEvery { aifaRepo.getMedicineByAic("008997064") } returns dulcolax

            viewModel.onBarcodeScanned("010730820708LL68")
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue(state.showResultDialog)
            assertTrue(state.isCode32Scan)
            assertEquals("008997064", state.scannedBarcodeData?.aic)
            assertEquals("010730820", state.scannedBarcodeData?.serialNumber)
            assertNull(state.scannedBarcodeData?.gtin)
            assertEquals(dulcolax, state.matchedAifaMedicine)

            // Resume and scan Buscopan IPZS DataMatrix (starts with "00")
            val buscopan = AifaMedicine(
                aic = "043962024",
                denominazione = "BUSCOPAN",
                descrizione = "10 MG COMPRESSE RIVESTITE- 30 COMPRESSE RIVESTITE",
                principioAttivo = "N-BUTILBROMURO DI JOSCINA",
                ditta = "GMM FARMA S.R.L.",
                forma = "Compresse rivestite",
                codiceAtc = "A03BB01",
                linkBugiardino = null,
                linkRcp = null
            )
            coEvery { aifaRepo.getMedicineByAic("043962024") } returns buscopan
            viewModel.resumeScanning()
            viewModel.onBarcodeScanned("000353159419XMP8")
            advanceUntilIdle()

            val state2 = viewModel.uiState.value
            assertTrue(state2.showResultDialog)
            assertTrue(state2.isCode32Scan)
            assertEquals("043962024", state2.scannedBarcodeData?.aic)
            assertEquals("000353159", state2.scannedBarcodeData?.serialNumber)
            assertEquals(buscopan, state2.matchedAifaMedicine)
        }

    @Test
    fun `onPhotoSelected prefers IPZS DataMatrix with serial when both Code 39 and DataMatrix are present`() =
        runTest(testDispatcher) {
            val mockBitmap = mockk<Bitmap>()
            val maalox = AifaMedicine(
                aic = "041056021",
                denominazione = "MAALOX REFLUSSO",
                descrizione = "20 MG COMPRESSE GASTRORESISTENTI- 14 COMPRESSE",
                principioAttivo = "PANTOPRAZOLO",
                ditta = "OPELLA HEALTHCARE ITALY S.R.L.",
                forma = "Compresse gastroresistenti",
                codiceAtc = "A02BC02",
                linkBugiardino = null,
                linkRcp = null
            )
            coEvery { aifaRepo.getMedicineByAic("041056021") } returns maalox
            coEvery { imageBarcodeDecoder.decodeFromBitmap(mockBitmap) } returns listOf(
                "174XSP",
                "0042118435174XSP"
            )

            viewModel.onPhotoSelected(mockBitmap)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue(state.showResultDialog)
            assertTrue(state.isCode32Scan)
            assertEquals("041056021", state.scannedBarcodeData?.aic)
            assertEquals("004211843", state.scannedBarcodeData?.serialNumber)
            assertEquals(maalox, state.matchedAifaMedicine)
        }

    @Test
    fun `onPhotoSelected opportunistically extracts SCAD text expiry when photo only has Code 32`() =
        runTest(testDispatcher) {
            val mockBitmap = mockk<Bitmap>()
            coEvery { imageBarcodeDecoder.decodeFromBitmap(mockBitmap) } returns listOf("A0D4YB4")
            coEvery { imageTextRecognizer.recognizeText(mockBitmap) } returns "LOT 25A123\nSCAD 08/2029"

            viewModel.onPhotoSelected(mockBitmap)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue(state.showResultDialog)
            assertEquals("012745028", state.scannedBarcodeData?.aic)
            assertEquals(LocalDate.of(2029, 8, 31), state.manualExpiryDate)
            assertTrue(state.ocrMatchedExpiryText?.contains("08/2029") == true)
        }

    @Test
    fun `onBarcodesScanned fast-finalizes immediately (0 ms) when same frame carries both AIC and GS1 expiry`() =
        runTest(testDispatcher) {
            val buscopan = AifaMedicine(
                aic = "043962024",
                denominazione = "BUSCOPAN",
                descrizione = "10 MG COMPRESSE RIVESTITE- 30 COMPRESSE RIVESTITE",
                principioAttivo = "N-BUTILBROMURO DI JOSCINA",
                ditta = "GMM FARMA S.R.L.",
                forma = "Compresse rivestite",
                codiceAtc = "A03BB01",
                linkBugiardino = null,
                linkRcp = null
            )
            coEvery { aifaRepo.getMedicineByAic("043962024") } returns buscopan

            viewModel.onBarcodesScanned(
                listOf(
                    "https://promo.example.com/buscopan",
                    "0003531594",
                    "19XMP8",
                    "000353159419XMP8",
                    "01080324720297241728053110LOT42"
                )
            )
            // Only run immediate tasks at t = 0 ms (no waiting for fusion window!)
            runCurrent()

            val state = viewModel.uiState.value
            assertTrue(state.showResultDialog)
            assertTrue(state.isCode32Scan)
            assertEquals("043962024", state.scannedBarcodeData?.aic)
            assertEquals("08032472029724", state.scannedBarcodeData?.gtin)
            assertEquals(LocalDate.of(2028, 5, 31), state.scannedBarcodeData?.expirationDate)
            assertEquals("LOT42", state.scannedBarcodeData?.lotNumber)
            assertEquals("000353159", state.scannedBarcodeData?.serialNumber)
            assertEquals(buscopan, state.matchedAifaMedicine)
        }

    @Test
    fun `silent fusion window merges Code 32 from frame 1 with GS1 DataMatrix arriving 150ms later`() =
        runTest(testDispatcher) {
            val buscopan = AifaMedicine(
                aic = "043962024",
                denominazione = "BUSCOPAN",
                descrizione = "10 MG COMPRESSE RIVESTITE- 30 COMPRESSE RIVESTITE",
                principioAttivo = "N-BUTILBROMURO DI JOSCINA",
                ditta = "GMM FARMA S.R.L.",
                forma = "Compresse rivestite",
                codiceAtc = "A03BB01",
                linkBugiardino = null,
                linkRcp = null
            )
            coEvery { aifaRepo.getMedicineByAic("043962024") } returns buscopan

            // Frame 1 (t = 0 ms): only Code 39 detected -> stays silently scanning
            viewModel.onBarcodesScanned(listOf("19XMP8"))
            advanceTimeBy(150L)
            runCurrent()
            assertTrue(viewModel.uiState.value.isScanning)
            assertFalse(viewModel.uiState.value.showResultDialog)

            // Frame 2 (t = 150 ms): IPZS DataMatrix + GS1 DataMatrix arrive -> completes immediately!
            viewModel.onBarcodesScanned(listOf("000353159419XMP8", "01080324720297241728053110LOT42"))
            runCurrent()

            val state = viewModel.uiState.value
            assertFalse(state.isScanning)
            assertTrue(state.showResultDialog)
            assertEquals("043962024", state.scannedBarcodeData?.aic)
            assertEquals("000353159", state.scannedBarcodeData?.serialNumber)
            assertEquals(LocalDate.of(2028, 5, 31), state.scannedBarcodeData?.expirationDate)
            assertEquals("LOT42", state.scannedBarcodeData?.lotNumber)
            assertEquals(buscopan, state.matchedAifaMedicine)
        }

    @Test
    fun `silent fusion window ignores adjacent promotional QR when valid optical stamp arrives within window`() =
        runTest(testDispatcher) {
            val dulcolax = AifaMedicine(
                aic = "008997064",
                denominazione = "DULCOLAX",
                descrizione = "<5 MG COMPRESSE RIVESTITE> 40 COMPRESSE RIVESTITE",
                principioAttivo = "BISACODILE",
                ditta = "OPELLA HEALTHCARE ITALY S.R.L.",
                forma = "Compresse rivestite",
                codiceAtc = "A06AB02",
                linkBugiardino = null,
                linkRcp = null
            )
            coEvery { aifaRepo.getMedicineByAic("008997064") } returns dulcolax

            // Frame 1 (t = 0 ms): unknown promotional QR does NOT abort scan immediately
            viewModel.onBarcodesScanned(listOf("https://promo.example.com/dulcolax"))
            advanceTimeBy(250L)
            runCurrent()
            assertTrue(viewModel.uiState.value.isScanning)
            assertFalse(viewModel.uiState.value.showResultDialog)

            // Frame 2 (t = 250 ms): Dulcolax IPZS DataMatrix arrives -> replaces unknown timer & discards QR
            viewModel.onBarcodesScanned(listOf("010730820708LL68"))
            advanceTimeBy(ScannerViewModel.FUSION_WINDOW_MS)
            runCurrent()

            val state = viewModel.uiState.value
            assertTrue(state.showResultDialog)
            assertTrue(state.isCode32Scan)
            assertEquals("008997064", state.scannedBarcodeData?.aic)
            assertEquals("010730820", state.scannedBarcodeData?.serialNumber)
            assertEquals(dulcolax, state.matchedAifaMedicine)
        }
}
