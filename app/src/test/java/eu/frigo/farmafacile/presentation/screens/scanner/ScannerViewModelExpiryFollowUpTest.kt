package eu.frigo.farmafacile.presentation.screens.scanner

import androidx.lifecycle.SavedStateHandle
import eu.frigo.farmafacile.core.barcode.PharmaBarcodeClassifier
import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.core.scanner.ImageBarcodeDecoder
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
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
    private lateinit var vm: ScannerViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        aifaRepo = mockk(relaxed = true)
        vm = ScannerViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "home")),
            barcodeAnalyzerFactory = mockk<BarcodeFrameAnalyzerFactory>(relaxed = true),
            imageBarcodeDecoder = mockk<ImageBarcodeDecoder>(relaxed = true),
            barcodeClassifier = PharmaBarcodeClassifier(Gs1DataMatrixParser()),
            aifaCatalogRepository = aifaRepo,
            medicalDeviceRepository = mockk<MedicalDeviceRepository>(relaxed = true),
            userMedicineRepository = mockk<UserMedicineRepository>(relaxed = true),
            reminderScheduler = mockk<ReminderScheduler>(relaxed = true),
            ioDispatcher = Dispatchers.Unconfined
        )
    }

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
}
