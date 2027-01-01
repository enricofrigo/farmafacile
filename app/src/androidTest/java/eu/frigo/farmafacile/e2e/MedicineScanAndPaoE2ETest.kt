package eu.frigo.farmafacile.e2e

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import eu.frigo.farmafacile.data.repository.MedicineListRepositoryImpl
import eu.frigo.farmafacile.data.repository.UserMedicineRepositoryImpl
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import eu.frigo.farmafacile.presentation.screens.detail.FilterUrgency
import eu.frigo.farmafacile.presentation.screens.detail.ListDetailViewModel
import eu.frigo.farmafacile.presentation.screens.scanner.ScannerViewModel
import eu.frigo.farmafacile.testing.FakeBarcodeFrameAnalyzerFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.LocalDate

/**
 * E2E-2: End-to-end flow covering Italian Code 32 optical stamp scan -> offline AIFA DB match ->
 * Quick Month/Year expiry -> Room persistence -> Mark Opened PAO -> Effective expiry & filter ->
 * GS1 DataMatrix duplicate serial detection.
 */
@RunWith(AndroidJUnit4::class)
class MedicineScanAndPaoE2ETest {

    private lateinit var aifaDb: AifaCatalogDatabase
    private lateinit var userDb: MedTrackUserDatabase
    private lateinit var userMedicineRepo: UserMedicineRepositoryImpl
    private lateinit var listRepo: MedicineListRepositoryImpl
    private val syncedMedicineIds = mutableListOf<String>()

    private val recordingReminderScheduler = object : ReminderScheduler {
        override suspend fun reconcileAll() = Unit
        override suspend fun syncMedicineReminders(medicineId: String) {
            syncedMedicineIds.add(medicineId)
        }
        override suspend fun cancelMedicineReminders(medicineId: String) = Unit
    }

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        aifaDb = Room.inMemoryDatabaseBuilder(context, AifaCatalogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        userDb = Room.inMemoryDatabaseBuilder(context, MedTrackUserDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        userMedicineRepo = UserMedicineRepositoryImpl(userDb.userMedicineDao(), Gson(), Dispatchers.Unconfined)
        listRepo = MedicineListRepositoryImpl(userDb.medicineListDao(), Dispatchers.Unconfined)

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
            aifaDb.aifaMedicineDao().upsertMedicines(
                listOf(
                    AifaMedicine(
                        aic = "012745028",
                        denominazione = "TACHIPIRINA 500 MG",
                        descrizione = "20 COMPRESSE",
                        principioAttivo = "PARACETAMOLO",
                        ditta = "ANGELINI",
                        forma = "Compresse",
                        codiceAtc = "N02BE01",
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
    }

    @Test
    fun code32ScanToPaoAndGs1DuplicateSerialFlow(): Unit = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val client = okhttp3.OkHttpClient()
        val snapshotRemote = CatalogSnapshotRemoteDataSource(ctx, client, ResilientFileDownloader(client), Gson())
        val snapshotImporter = SqliteSnapshotImporter(ctx, aifaDb)
        val aifaRepo = AifaCatalogRepositoryImpl(
            aifaMedicineDao = aifaDb.aifaMedicineDao(),
            catalogMetadataDao = aifaDb.catalogMetadataDao(),
            remoteDataSource = snapshotRemote,
            snapshotImporter = snapshotImporter,
            ioDispatcher = Dispatchers.Unconfined
        )
        val deviceRepo = MedicalDeviceRepositoryImpl(
            medicalDeviceDao = aifaDb.medicalDeviceDao(),
            catalogMetadataDao = aifaDb.catalogMetadataDao(),
            remoteDataSource = snapshotRemote,
            snapshotImporter = snapshotImporter,
            ioDispatcher = Dispatchers.Unconfined
        )

        val scannerVm = ScannerViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "home-list")),
            barcodeAnalyzerFactory = FakeBarcodeFrameAnalyzerFactory(),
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
            imageBarcodeDecoder = object : eu.frigo.farmafacile.core.scanner.ImageBarcodeDecoder {
                override suspend fun decodeFromBitmap(bitmap: android.graphics.Bitmap): List<String> = emptyList()
            },
            imageTextRecognizer = object : eu.frigo.farmafacile.core.scanner.ImageTextRecognizer {
                override suspend fun recognizeText(bitmap: android.graphics.Bitmap): String = ""
            },
            barcodeClassifier = PharmaBarcodeClassifier(Gs1DataMatrixParser()),
            expiryTextParser = eu.frigo.farmafacile.core.expiry.ExpiryTextParser(),
            aifaCatalogRepository = aifaRepo,
            medicalDeviceRepository = deviceRepo,
            userMedicineRepository = userMedicineRepo,
            reminderScheduler = recordingReminderScheduler,
            ioDispatcher = Dispatchers.Unconfined
        )

        // 1. Scan Italian Code 32 optical stamp (Tachipirina AIC 012745028 -> A0D4YB4)
        scannerVm.onBarcodeScanned("A0D4YB4")
        waitUntil { scannerVm.uiState.value.showResultDialog }

        assertTrue(scannerVm.uiState.value.isCode32Scan)
        assertEquals("TACHIPIRINA 500 MG", scannerVm.uiState.value.matchedAifaMedicine?.denominazione)

        // 2. Pick Month/Year expiry & save
        val pickedExpiry = LocalDate.of(2028, 10, 31)
        scannerVm.onManualExpiryDateChanged(pickedExpiry)
        scannerVm.saveMedicine()
        waitUntil { scannerVm.uiState.value.saveSuccess }

        val savedMeds = userMedicineRepo.getMedicinesByList("home-list").first()
        assertEquals(1, savedMeds.size)
        val savedMed = savedMeds.first()
        assertEquals("012745028", savedMed.aic)
        assertEquals(pickedExpiry, savedMed.expiryDate)
        assertTrue(savedMed.id in syncedMedicineIds)

        // 3. Mark opened today with 30-day PAO via ListDetailViewModel and verify effective PAO filter
        val fakeSettings = object : SettingsRepository {
            override fun getExpiryReminderDays(): Flow<Int> = flowOf(30)
            override suspend fun setExpiryReminderDays(days: Int) = Unit
            override fun hasInitializedDefaultList(): Flow<Boolean> = flowOf(true)
            override suspend fun setDefaultListInitialized(initialized: Boolean) = Unit
            override fun isCatalogAutoSyncEnabled(): Flow<Boolean> = flowOf(false)
            override suspend fun setCatalogAutoSyncEnabled(enabled: Boolean) = Unit
            override fun isCatalogBannerDismissed(): Flow<Boolean> = flowOf(false)
            override suspend fun setCatalogBannerDismissed(dismissed: Boolean) = Unit
        }
        val detailVm = ListDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("listId" to "home-list")),
            listRepository = listRepo,
            userMedicineRepository = userMedicineRepo,
            aifaCatalogRepository = aifaRepo,
            medicalDeviceRepository = deviceRepo,
            settingsRepository = fakeSettings,
            reminderScheduler = recordingReminderScheduler,
            clock = Clock.systemDefaultZone()
        )
        detailVm.markOpenedToday(savedMed)
        waitUntil { userMedicineRepo.getMedicineById(savedMed.id)?.openedDate != null }

        val updatedMed = userMedicineRepo.getMedicineById(savedMed.id)
        assertNotNull(updatedMed?.openedDate)
        assertEquals(30, updatedMed?.paoDays)

        detailVm.onFilterSelected(FilterUrgency.OPENED_PAO)
        val detailState = detailVm.uiState.first { it.activeFilter == FilterUrgency.OPENED_PAO && it.filteredMedicines.isNotEmpty() }
        assertEquals(1, detailState.filteredMedicines.size)
        assertTrue(detailState.filteredMedicines.first().effectiveExpiry.isPaoDriven)

        // 4. Scan GS1 DataMatrix with serial SN-BOX-1, save, and verify duplicate warning on second scan
        scannerVm.resumeScanning()
        val gs1Box1 = "]d201080001274502841728100010LOT42\u001D21SN-BOX-1"
        scannerVm.onBarcodeScanned(gs1Box1)
        waitUntil { scannerVm.uiState.value.showResultDialog }
        scannerVm.saveMedicine()
        waitUntil { scannerVm.uiState.value.saveSuccess }

        scannerVm.resumeScanning()
        scannerVm.onBarcodeScanned(gs1Box1)
        waitUntil { scannerVm.uiState.value.showResultDialog }
        assertEquals("TACHIPIRINA 500 MG", scannerVm.uiState.value.duplicateSerialMedicineName)
    }

    private suspend fun waitUntil(timeoutMs: Long = 3000L, condition: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("Timed out waiting for condition in E2E test")
            }
            kotlinx.coroutines.delay(25)
        }
    }
}
