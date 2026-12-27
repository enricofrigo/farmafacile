package eu.frigo.farmafacile.e2e

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.gson.Gson
import eu.frigo.farmafacile.core.barcode.PharmaBarcodeClassifier
import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import eu.frigo.farmafacile.data.local.aifa.AifaCatalogDatabase
import eu.frigo.farmafacile.data.local.aifa.SqliteSnapshotImporter
import eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase
import eu.frigo.farmafacile.data.local.user.MedicineListEntity
import eu.frigo.farmafacile.data.remote.ResilientFileDownloader
import eu.frigo.farmafacile.data.remote.catalog.CatalogSnapshotRemoteDataSource
import eu.frigo.farmafacile.data.repository.AifaCatalogRepositoryImpl
import eu.frigo.farmafacile.data.repository.MedicalDeviceRepositoryImpl
import eu.frigo.farmafacile.data.repository.UserMedicineRepositoryImpl
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.model.MedicalDevice
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import eu.frigo.farmafacile.integration.zxing.ZxingBarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.integration.zxing.ZxingImageBarcodeDecoder
import eu.frigo.farmafacile.presentation.screens.scanner.PhotoBitmapLoader
import eu.frigo.farmafacile.presentation.screens.scanner.ScannerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * End-to-End suite validating real smartphone photographs of 4 Italian pharmacy products:
 * 1. Lasonil Antidolore 10% Gel (Bayer) - Bollino Ottico A042154017 (AIFA)
 * 2. Plasil 10mg/10ml Sciroppo (Sanofi) - Bollino Ottico A020766022 (AIFA)
 * 3. GrinTuss Adulti Sciroppo (Aboca) - Upside-down GS1 UDI DataMatrix + Code 32 A927091227 (RDM)
 * 4. Golamir 20 compresse (Aboca) - GS1 UDI DataMatrix + Code 32 A987478777 (RDM)
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class FourRealProductsEndToEndTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var aifaDb: AifaCatalogDatabase
    private lateinit var userDb: MedTrackUserDatabase
    private lateinit var aifaRepo: AifaCatalogRepositoryImpl
    private lateinit var deviceRepo: MedicalDeviceRepositoryImpl
    private lateinit var userMedRepo: UserMedicineRepositoryImpl

    private val noopReminderScheduler = object : ReminderScheduler {
        override suspend fun reconcileAll() = Unit
        override suspend fun syncMedicineReminders(medicineId: String) = Unit
        override suspend fun cancelMedicineReminders(medicineId: String) = Unit
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()

        aifaDb = Room.inMemoryDatabaseBuilder(context, AifaCatalogDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        userDb = Room.inMemoryDatabaseBuilder(context, MedTrackUserDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()

        val client = OkHttpClient()
        val downloader = ResilientFileDownloader(client)
        val snapshotRemote = CatalogSnapshotRemoteDataSource(context, client, downloader, Gson())
        val snapshotImporter = SqliteSnapshotImporter(context, aifaDb)
        aifaRepo = AifaCatalogRepositoryImpl(
            aifaMedicineDao = aifaDb.aifaMedicineDao(),
            catalogMetadataDao = aifaDb.catalogMetadataDao(),
            remoteDataSource = snapshotRemote,
            snapshotImporter = snapshotImporter,
            ioDispatcher = Dispatchers.Unconfined
        )
        deviceRepo = MedicalDeviceRepositoryImpl(
            medicalDeviceDao = aifaDb.medicalDeviceDao(),
            catalogMetadataDao = aifaDb.catalogMetadataDao(),
            remoteDataSource = snapshotRemote,
            snapshotImporter = snapshotImporter,
            ioDispatcher = Dispatchers.Unconfined
        )
        userMedRepo = UserMedicineRepositoryImpl(userDb.userMedicineDao(), Gson(), Dispatchers.Unconfined)

        runBlocking<Unit> {
            userDb.medicineListDao().insertOrUpdate(
                MedicineListEntity("home", "Casa", null, false, null, null, 1000L, 1000L)
            )
            // Seed official AIFA entries for Lasonil and Plasil
            aifaDb.aifaMedicineDao().upsertMedicines(
                listOf(
                    AifaMedicine(
                        aic = "042154017",
                        denominazione = "LASONIL ANTIDOLORE",
                        descrizione = "10% GEL TUBO 50 G",
                        principioAttivo = "IBUPROFENE SALE DI LISINA",
                        ditta = "BAYER S.P.A.",
                        forma = "Gel",
                        codiceAtc = "M02AA13",
                        linkBugiardino = "https://medicinali.aifa.gov.it/",
                        linkRcp = null,
                        statoAmministrativo = "Autorizzata",
                        fornitura = "OTC"
                    ),
                    AifaMedicine(
                        aic = "020766022",
                        denominazione = "PLASIL",
                        descrizione = "10 MG/10 ML SCIROPPO FLACONE 120 ML",
                        principioAttivo = "METOCLOPRAMIDE CLORIDRATO",
                        ditta = "SANOFI S.R.L.",
                        forma = "Sciroppo",
                        codiceAtc = "A03FA01",
                        linkBugiardino = "https://medicinali.aifa.gov.it/",
                        linkRcp = null,
                        statoAmministrativo = "Autorizzata",
                        fornitura = "RR"
                    )
                )
            )
            // Seed realistic RDM entries for Aboca GrinTuss & Golamir (using manufacturer REF codes as in real RDM!)
            aifaDb.medicalDeviceDao().upsertDevices(
                listOf(
                    MedicalDevice(
                        rdmId = "1465123",
                        denominazioneCommerciale = "GRINTUSS ADULTI SCIROPPO",
                        fabbricante = "ABOCA S.P.A. SOCIETA' AGRICOLA",
                        codCatalogoFabbrAss = "GRIASR5",
                        classificazioneCnd = "G04",
                        descrizioneCnd = "Dispositivi apparato respiratorio",
                        tipologiaDm = "DM",
                        isIscrittoRepertorio = true
                    ),
                    MedicalDevice(
                        rdmId = "1742089",
                        denominazioneCommerciale = "GOLAMIR 2ACT COMPRESSE",
                        fabbricante = "ABOCA S.P.A. SOCIETA' AGRICOLA",
                        codCatalogoFabbrAss = "GOLAC20",
                        classificazioneCnd = "G04",
                        descrizioneCnd = "Dispositivi cavo orofaringeo",
                        tipologiaDm = "DM",
                        isIscrittoRepertorio = true
                    )
                )
            )
        }
    }

    @After
    fun tearDown() {
        aifaDb.close()
        userDb.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `Lasonil real photo decodes Code 32 A042154017, ignores serial, and retrieves AIFA medicine`() =
        runTest(testDispatcher) {
            val vm = createScannerVm()
            vm.onPhotoSelected(loadPhoto("fixtures/real_lasonil_bollino.jpg"))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertTrue(state.showResultDialog)
            assertTrue(state.isCode32Scan)
            assertEquals("042154017", state.scannedBarcodeData?.aic)
            assertEquals("LASONIL ANTIDOLORE", state.matchedAifaMedicine?.denominazione)
            assertEquals("IBUPROFENE SALE DI LISINA", state.matchedAifaMedicine?.principioAttivo)
        }

    @Test
    fun `Plasil real photo decodes Code 32 A020766022, ignores serial, and retrieves AIFA medicine`() =
        runTest(testDispatcher) {
            val vm = createScannerVm()
            vm.onPhotoSelected(loadPhoto("fixtures/real_plasil_bollino.jpg"))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertTrue(state.showResultDialog)
            assertTrue(state.isCode32Scan)
            assertEquals("020766022", state.scannedBarcodeData?.aic)
            assertEquals("PLASIL", state.matchedAifaMedicine?.denominazione)
            assertEquals("METOCLOPRAMIDE CLORIDRATO", state.matchedAifaMedicine?.principioAttivo)
        }

    @Test
    fun `GrinTuss upside-down photo decodes BOTH GS1 DataMatrix and Code 32 A927091227 and finds RDM via offline search`() =
        runTest(testDispatcher) {
            val vm = createScannerVm()
            vm.onPhotoSelected(loadPhoto("fixtures/real_grintuss_udidatamatrix_code32.jpg"))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertTrue(state.showResultDialog)
            assertEquals("927091227", state.scannedBarcodeData?.aic)
            assertEquals("08032472037941", state.scannedBarcodeData?.gtin)
            assertEquals(LocalDate.of(2028, 1, 22), state.scannedBarcodeData?.expirationDate)
            assertEquals("25G2444", state.scannedBarcodeData?.lotNumber)

            // RDM only has manufacturer SKU GRIASR5 -> offline search finds GRINTUSS ADULTI SCIROPPO
            vm.onManualNameChanged("GrinTuss")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.deviceSuggestions.any { it.denominazioneCommerciale.contains("GRINTUSS") })

            vm.selectDeviceSuggestion(vm.uiState.value.deviceSuggestions.first())
            vm.saveMedicine()
            advanceUntilIdle()

            val saved = userMedRepo.getMedicinesByList("home").first().first()
            assertEquals("GRINTUSS ADULTI SCIROPPO", saved.name)
            assertEquals(LocalDate.of(2028, 1, 22), saved.expiryDate)
            assertEquals("25G2444", saved.lotNumber)
            assertEquals("927091227", saved.aic)

            // Re-scanning GrinTuss later automatically recalls the previously saved product locally
            val secondVm = createScannerVm()
            secondVm.onPhotoSelected(loadPhoto("fixtures/real_grintuss_udidatamatrix_code32.jpg"))
            advanceUntilIdle()
            assertEquals("GRINTUSS ADULTI SCIROPPO", secondVm.uiState.value.manualName)
            assertEquals("927091227", secondVm.uiState.value.scannedBarcodeData?.aic)
        }

    @Test
    fun `Golamir real photo decodes BOTH GS1 DataMatrix and Code 32 A987478777 and finds RDM via offline search`() =
        runTest(testDispatcher) {
            val vm = createScannerVm()
            vm.onPhotoSelected(loadPhoto("fixtures/real_golamir_udidatamatrix_code32.jpg"))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertTrue(state.showResultDialog)
            assertEquals("987478777", state.scannedBarcodeData?.aic)
            assertEquals("08032472029724", state.scannedBarcodeData?.gtin)
            assertEquals(LocalDate.of(2027, 8, 9), state.scannedBarcodeData?.expirationDate)
            assertEquals("24I1335", state.scannedBarcodeData?.lotNumber)

            vm.onManualNameChanged("Golamir")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.deviceSuggestions.any { it.denominazioneCommerciale.contains("GOLAMIR") })
        }

    private fun createScannerVm() = ScannerViewModel(
        savedStateHandle = SavedStateHandle(mapOf("listId" to "home")),
        barcodeAnalyzerFactory = ZxingBarcodeFrameAnalyzerFactory(),
        textOcrAnalyzerFactory = eu.frigo.farmafacile.core.scanner.TextOcrFrameAnalyzerFactory {
            object : eu.frigo.farmafacile.core.scanner.TextOcrFrameAnalyzer {
                override fun analyze(
                    imageProxy: androidx.camera.core.ImageProxy,
                    onTextDetected: (String) -> Unit
                ) {
                    imageProxy.close()
                }
                override fun close() = Unit
            }
        },
        imageBarcodeDecoder = ZxingImageBarcodeDecoder(),
        imageTextRecognizer = object : eu.frigo.farmafacile.core.scanner.ImageTextRecognizer {
            override suspend fun recognizeText(bitmap: android.graphics.Bitmap): String = ""
        },
        barcodeClassifier = PharmaBarcodeClassifier(Gs1DataMatrixParser()),
        expiryTextParser = eu.frigo.farmafacile.core.expiry.ExpiryTextParser(),
        aifaCatalogRepository = aifaRepo,
        medicalDeviceRepository = deviceRepo,
        userMedicineRepository = userMedRepo,
        reminderScheduler = noopReminderScheduler,
        ioDispatcher = Dispatchers.Unconfined
    )

    private fun loadPhoto(resourcePath: String) =
        PhotoBitmapLoader.decodeFromBytes(
            javaClass.classLoader!!.getResourceAsStream(resourcePath)!!.use { it.readBytes() }
        ).also { assertNotNull("Failed to load $resourcePath", it) }!!
}
