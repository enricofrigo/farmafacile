package eu.frigo.farmafacile.e2e

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.gson.Gson
import eu.frigo.farmafacile.core.barcode.PharmaBarcodeClassifier
import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.data.local.aifa.AifaCatalogDatabase
import eu.frigo.farmafacile.data.local.aifa.SqliteSnapshotImporter
import eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase
import eu.frigo.farmafacile.data.local.user.MedicineListEntity
import eu.frigo.farmafacile.data.notifications.AlarmGateway
import eu.frigo.farmafacile.data.notifications.AlarmKeySpec
import eu.frigo.farmafacile.data.notifications.ReminderCoordinator
import eu.frigo.farmafacile.data.notifications.ScheduledAlarmStore
import eu.frigo.farmafacile.data.remote.ResilientFileDownloader
import eu.frigo.farmafacile.data.remote.catalog.CatalogSnapshotRemoteDataSource
import eu.frigo.farmafacile.data.repository.AifaCatalogRepositoryImpl
import eu.frigo.farmafacile.data.repository.DoseLogRepositoryImpl
import eu.frigo.farmafacile.data.repository.MedicalDeviceRepositoryImpl
import eu.frigo.farmafacile.data.repository.MedicineListRepositoryImpl
import eu.frigo.farmafacile.data.repository.UserMedicineRepositoryImpl
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.model.MedicalDevice
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.integration.zxing.ZxingBarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.integration.zxing.ZxingImageBarcodeDecoder
import eu.frigo.farmafacile.integration.zxing.ZxingLuminanceDecoder
import eu.frigo.farmafacile.presentation.screens.scanner.ScannerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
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
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * End-to-End test using an actual smartphone photograph (`real_box_datamatrix_code32.jpg`)
 * containing BOTH:
 * 1. GS1 DataMatrix: (01)08032472029724 (17)270809 (10)24I1335
 * 2. Italian Code 32 barcode: WFQGQS -> A987478777 (valid MINSAN/AIC mod-10 check digit)
 *
 * Exercises the complete real pipeline on the `fdroid` FOSS stack:
 * Real JPEG Bitmap -> Y-Plane -> ZxingLuminanceDecoder -> PharmaBarcodeClassifier ->
 * ScannerViewModel -> Room AIFA/RDM Catalog lookup -> MedTrackUserDatabase save ->
 * ReminderCoordinator alarm scheduling.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class RealPhotoScanAndRetrieveEndToEndTest {

    private val testDispatcher = StandardTestDispatcher()
    private val fixedClock: Clock = Clock.fixed(Instant.parse("2026-12-21T09:00:00Z"), ZoneOffset.UTC)

    private lateinit var context: Context
    private lateinit var aifaDb: AifaCatalogDatabase
    private lateinit var userDb: MedTrackUserDatabase
    private lateinit var aifaRepo: AifaCatalogRepositoryImpl
    private lateinit var deviceRepo: MedicalDeviceRepositoryImpl
    private lateinit var userMedRepo: UserMedicineRepositoryImpl
    private lateinit var listRepo: MedicineListRepositoryImpl
    private lateinit var doseLogRepo: DoseLogRepositoryImpl
    private lateinit var coordinator: ReminderCoordinator

    private val scheduledAlarmUris = mutableSetOf<String>()
    private val decoder = ZxingLuminanceDecoder()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()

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
        listRepo = MedicineListRepositoryImpl(userDb.medicineListDao(), Dispatchers.Unconfined)
        doseLogRepo = DoseLogRepositoryImpl(userDb.doseLogDao(), fixedClock, Dispatchers.Unconfined)

        val alarmStore = object : ScheduledAlarmStore {
            override suspend fun getScheduledUris(): Set<String> = scheduledAlarmUris.toSet()
            override suspend fun saveScheduledUris(uris: Set<String>) {
                scheduledAlarmUris.clear()
                scheduledAlarmUris.addAll(uris)
            }
        }
        val alarmGateway = object : AlarmGateway {
            override fun scheduleExpiryAlarm(medicine: UserMedicine, listName: String, daysBefore: Int, triggerAtMillis: Long): String =
                AlarmKeySpec.expiryUri(medicine.id, daysBefore)
            override fun scheduleDosageAlarm(medicine: UserMedicine, timeStr: String, scheduledTimeIso: String, triggerAtMillis: Long): String =
                AlarmKeySpec.dosageUri(medicine.id, timeStr)
            override fun scheduleSnoozeAlarm(medicineId: String, medicineName: String, scheduledTimeIso: String, instructions: String?, triggerAtMillis: Long): String =
                AlarmKeySpec.snoozeUri(medicineId, scheduledTimeIso)
            override fun cancelAlarmByUri(uriString: String) {
                scheduledAlarmUris.remove(uriString)
            }
        }
        val settingsRepo = object : SettingsRepository {
            override fun getExpiryReminderDays(): Flow<Int> = flowOf(30)
            override suspend fun setExpiryReminderDays(days: Int) = Unit
            override fun hasInitializedDefaultList(): Flow<Boolean> = flowOf(true)
            override suspend fun setDefaultListInitialized(initialized: Boolean) = Unit
            override fun isCatalogAutoSyncEnabled(): Flow<Boolean> = flowOf(false)
            override suspend fun setCatalogAutoSyncEnabled(enabled: Boolean) = Unit
            override fun isCatalogBannerDismissed(): Flow<Boolean> = flowOf(false)
            override suspend fun setCatalogBannerDismissed(dismissed: Boolean) = Unit
        }
        coordinator = ReminderCoordinator(
            userMedicineRepository = userMedRepo,
            medicineListRepository = listRepo,
            doseLogRepository = doseLogRepo,
            settingsRepository = settingsRepo,
            alarmGateway = alarmGateway,
            alarmStore = alarmStore,
            clock = fixedClock
        )

        runBlocking<Unit> {
            userDb.medicineListDao().insertOrUpdate(
                MedicineListEntity(
                    id = "home-list",
                    name = "Casa",
                    description = "Armadietto principale",
                    isShared = false,
                    driveFileId = null,
                    driveFolderName = null,
                    createdAt = 1000L,
                    updatedAt = 1000L
                )
            )
            // Seed offline catalogs matching the real photographed box:
            // 1. RDM Medical Device matched by GTIN 8032472029724 (from GS1 AI 01 = 08032472029724)
            aifaDb.medicalDeviceDao().upsertDevices(
                listOf(
                    MedicalDevice(
                        rdmId = "2145678",
                        denominazioneCommerciale = "DISPOSITIVO MEDICO TEST REAL BOX",
                        fabbricante = "FARMACEUTICA ITALIA SRL",
                        codCatalogoFabbrAss = "8032472029724",
                        classificazioneCnd = "M0401",
                        descrizioneCnd = "Dispositivo uso topico",
                        tipologiaDm = "DM",
                        isIscrittoRepertorio = true
                    )
                )
            )
            // 2. AIFA / MINSAN entry matched by Code 32 decoded code 987478777
            aifaDb.aifaMedicineDao().upsertMedicines(
                listOf(
                    AifaMedicine(
                        aic = "987478777",
                        denominazione = "PRODOTTO MINSAN A987478777",
                        descrizione = "CONFEZIONE REALE",
                        principioAttivo = "PRINCIPIO ATTIVO TEST",
                        ditta = "FARMACEUTICA ITALIA SRL",
                        forma = "Soluzione",
                        codiceAtc = null,
                        linkBugiardino = "https://medicinali.aifa.gov.it/",
                        linkRcp = null,
                        statoAmministrativo = "Autorizzato",
                        fornitura = "SOP"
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
    fun `E2E scans real DataMatrix from photo, retrieves product by GTIN, persists to Room and schedules expiry alarms`() =
        runTest(testDispatcher) {
            val bitmap = loadFixtureBitmap()
            val dmCrop = cropRelative(bitmap, xFrac = 0.62, yFrac = 0.08, wFrac = 0.30, hFrac = 0.28)
            val (yPlane, w, h) = toLuminanceYPlane(dmCrop)

            val rawDecoded = decoder.decode(yPlane, w, h, rotationDegrees = 0)
            assertNotNull("ZXing must decode DataMatrix from real photo", rawDecoded)

            val scannerVm = createScannerViewModel()
            scannerVm.onBarcodeScanned(rawDecoded!!)
            advanceUntilIdle()

            val state = scannerVm.uiState.value
            assertTrue(state.showResultDialog)
            assertEquals("08032472029724", state.scannedBarcodeData?.gtin)
            assertEquals(LocalDate.of(2027, 8, 9), state.scannedBarcodeData?.expirationDate)
            assertEquals("24I1335", state.scannedBarcodeData?.lotNumber)
            assertEquals("DISPOSITIVO MEDICO TEST REAL BOX", state.matchedMedicalDevice?.denominazioneCommerciale)

            // Save scanned item to Room and verify persistence + expiry reminders
            scannerVm.saveMedicine()
            advanceUntilIdle()

            val saved = userMedRepo.getMedicinesByList("home-list").first()
            assertEquals(1, saved.size)
            assertEquals("DISPOSITIVO MEDICO TEST REAL BOX", saved.first().name)
            assertEquals(LocalDate.of(2027, 8, 9), saved.first().expiryDate)
            assertEquals("24I1335", saved.first().lotNumber)
            assertTrue(
                "Expiry reminders must be scheduled for 2027-08-09",
                scheduledAlarmUris.any { it.startsWith(AlarmKeySpec.medicinePrefix(saved.first().id)) }
            )
        }

    @Test
    fun `E2E scans real Italian Code 32 barcode from photo, decodes A987478777, retrieves product and saves with Month-Year expiry`() =
        runTest(testDispatcher) {
            val bitmap = loadFixtureBitmap()
            val code32Crop = cropRelative(bitmap, xFrac = 0.15, yFrac = 0.68, wFrac = 0.65, hFrac = 0.28)
            val (yPlane, w, h) = toLuminanceYPlane(code32Crop)

            val rawDecoded = decoder.decode(yPlane, w, h, rotationDegrees = 0)
            assertNotNull("ZXing must decode Code 32 barcode from real photo", rawDecoded)
            assertEquals("XFRGRT", rawDecoded!!.trim('*'))

            val scannerVm = createScannerViewModel()
            scannerVm.onBarcodeScanned(rawDecoded)
            advanceUntilIdle()

            val state = scannerVm.uiState.value
            assertTrue(state.showResultDialog)
            assertTrue("Must be recognized as Italian Code 32 optical stamp", state.isCode32Scan)
            assertEquals("987478777", state.scannedBarcodeData?.aic)
            assertEquals("PRODOTTO MINSAN A987478777", state.matchedAifaMedicine?.denominazione)

            // Pick Month/Year expiry (2027/08 -> 2027-08-31) as on the physical box and save
            scannerVm.onManualExpiryDateChanged(LocalDate.of(2027, 8, 31))
            scannerVm.saveMedicine()
            advanceUntilIdle()

            val saved = userMedRepo.getMedicinesByList("home-list").first()
            assertEquals(1, saved.size)
            assertEquals("987478777", saved.first().aic)
            assertEquals(LocalDate.of(2027, 8, 31), saved.first().expiryDate)
            assertTrue(scheduledAlarmUris.any { it.startsWith(AlarmKeySpec.medicinePrefix(saved.first().id)) })
        }

    @Test
    fun `E2E onPhotoSelected decodes BOTH DataMatrix and Code 32 via PhotoBitmapLoader production path`() =
        runTest(testDispatcher) {
            val rawBytes = javaClass.classLoader!!
                .getResourceAsStream("fixtures/real_box_datamatrix_code32.jpg")!!
                .use { it.readBytes() }
            val fullPhoto = eu.frigo.farmafacile.presentation.screens.scanner.PhotoBitmapLoader.decodeFromBytes(rawBytes)
            assertNotNull("PhotoBitmapLoader must decode real JPEG bytes", fullPhoto)
            assertEquals(Bitmap.Config.ARGB_8888, fullPhoto!!.config)

            val scannerVm = createScannerViewModel()
            scannerVm.onPhotoSelected(fullPhoto)
            advanceUntilIdle()

            val state = scannerVm.uiState.value
            assertTrue("Dialog must open from full uncropped photo", state.showResultDialog)
            assertTrue("Code 32 optical stamp must be detected alongside DataMatrix", state.isCode32Scan)
            assertEquals("987478777", state.scannedBarcodeData?.aic)
            assertEquals("08032472029724", state.scannedBarcodeData?.gtin)
            assertEquals(LocalDate.of(2027, 8, 9), state.scannedBarcodeData?.expirationDate)
            assertEquals("24I1335", state.scannedBarcodeData?.lotNumber)
            assertEquals("PRODOTTO MINSAN A987478777", state.matchedAifaMedicine?.denominazione)

            scannerVm.saveMedicine()
            advanceUntilIdle()

            val saved = userMedRepo.getMedicinesByList("home-list").first()
            assertEquals(1, saved.size)
            assertEquals("987478777", saved.first().aic)
            assertEquals(LocalDate.of(2027, 8, 9), saved.first().expiryDate)
            assertEquals("24I1335", saved.first().lotNumber)
            assertTrue(scheduledAlarmUris.any { it.startsWith(AlarmKeySpec.medicinePrefix(saved.first().id)) })
        }

    @Test
    fun `E2E onPhotoSelected decodes real photo even when rotated 90 degrees or downsampled`() =
        runTest(testDispatcher) {
            val rawBytes = javaClass.classLoader!!
                .getResourceAsStream("fixtures/real_box_datamatrix_code32.jpg")!!
                .use { it.readBytes() }
            val downsampled = eu.frigo.farmafacile.presentation.screens.scanner.PhotoBitmapLoader.decodeFromBytes(
                rawBytes,
                maxSide = 1200
            )!!
            val matrix = android.graphics.Matrix().apply { postRotate(90f) }
            val rotated90 = Bitmap.createBitmap(downsampled, 0, 0, downsampled.width, downsampled.height, matrix, true)

            val scannerVm = createScannerViewModel()
            scannerVm.onPhotoSelected(rotated90)
            advanceUntilIdle()

            val state = scannerVm.uiState.value
            assertTrue("Must decode even when rotated 90° and downsampled", state.showResultDialog)
            assertTrue(
                state.scannedBarcodeData?.aic == "987478777" ||
                    state.scannedBarcodeData?.gtin == "08032472029724"
            )
        }

    private fun createScannerViewModel(): ScannerViewModel {
        val factory: BarcodeFrameAnalyzerFactory = ZxingBarcodeFrameAnalyzerFactory()
        return ScannerViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "home-list")),
            barcodeAnalyzerFactory = factory,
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
            reminderScheduler = coordinator,
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    private fun loadFixtureBitmap(): Bitmap {
        val stream = javaClass.classLoader!!.getResourceAsStream("fixtures/real_box_datamatrix_code32.jpg")
            ?: error("Missing test fixture fixtures/real_box_datamatrix_code32.jpg")
        return stream.use { BitmapFactory.decodeStream(it) }
            ?: error("BitmapFactory failed to decode real_box_datamatrix_code32.jpg")
    }

    private fun cropRelative(
        bmp: Bitmap,
        xFrac: Double,
        yFrac: Double,
        wFrac: Double,
        hFrac: Double
    ): Bitmap {
        val x = (bmp.width * xFrac).toInt().coerceIn(0, bmp.width - 1)
        val y = (bmp.height * yFrac).toInt().coerceIn(0, bmp.height - 1)
        val w = (bmp.width * wFrac).toInt().coerceIn(1, bmp.width - x)
        val h = (bmp.height * hFrac).toInt().coerceIn(1, bmp.height - y)
        return Bitmap.createBitmap(bmp, x, y, w, h)
    }

    private fun toLuminanceYPlane(bmp: Bitmap): Triple<ByteArray, Int, Int> {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val yPlane = ByteArray(w * h)
        for (i in pixels.indices) {
            val rgb = pixels[i]
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            val luma = ((77 * r + 150 * g + 29 * b) shr 8).coerceIn(0, 255)
            yPlane[i] = luma.toByte()
        }
        return Triple(yPlane, w, h)
    }
}
