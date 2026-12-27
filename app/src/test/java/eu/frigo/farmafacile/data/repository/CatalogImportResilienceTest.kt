package eu.frigo.farmafacile.data.repository

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.gson.Gson
import eu.frigo.farmafacile.data.local.aifa.AifaCatalogDatabase
import eu.frigo.farmafacile.data.local.aifa.SqliteSnapshotImporter
import eu.frigo.farmafacile.data.remote.DownloadFileValidators
import eu.frigo.farmafacile.data.remote.ResilientFileDownloader
import eu.frigo.farmafacile.data.remote.catalog.CatalogSnapshotRemoteDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import net.i2p.crypto.eddsa.EdDSAEngine
import net.i2p.crypto.eddsa.EdDSAPrivateKey
import net.i2p.crypto.eddsa.EdDSAPublicKey
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable
import net.i2p.crypto.eddsa.spec.EdDSAPrivateKeySpec
import net.i2p.crypto.eddsa.spec.EdDSAPublicKeySpec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CatalogImportResilienceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var db: AifaCatalogDatabase
    private lateinit var server: MockWebServer
    private lateinit var remoteDataSource: CatalogSnapshotRemoteDataSource
    private lateinit var importer: SqliteSnapshotImporter

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AifaCatalogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        server = MockWebServer()
        server.start()

        val client = OkHttpClient()
        val downloader = ResilientFileDownloader(client)
        remoteDataSource = CatalogSnapshotRemoteDataSource(
            cacheDir = tempFolder.newFolder("cache"),
            okHttpClient = client,
            downloader = downloader,
            gson = Gson(),
            manifestUrl = server.url("/manifest.json").toString(),
            manifestPublicKeyBase64 = "",
            allowInsecureUrlsForTesting = true
        )
        importer = SqliteSnapshotImporter(
            cacheDir = tempFolder.newFolder("import_cache"),
            database = db
        )
    }

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
    }

    @Test(expected = IOException::class)
    fun `validator rejects zero records`() {
        CatalogImportValidator.validateImportedCount("AIFA", importedCount = 0, previousCount = 0)
    }

    @Test(expected = IOException::class)
    fun `validator rejects import below 80 percent of previous catalog`() {
        CatalogImportValidator.validateImportedCount("AIFA", importedCount = 79, previousCount = 100)
    }

    @Test
    fun `validator accepts import at or above 80 percent and first-time imports`() {
        CatalogImportValidator.validateImportedCount("AIFA", importedCount = 80, previousCount = 100)
        CatalogImportValidator.validateImportedCount("AIFA", importedCount = 5, previousCount = 0)
    }

    @Test
    fun `validateGzipAndSha256 accepts valid archive and rejects wrong hash or html`() {
        val validGz = tempFolder.newFile("valid.sqlite.gz")
        GZIPOutputStream(FileOutputStream(validGz)).use { it.write("hello".toByteArray()) }
        val sha = DownloadFileValidators.computeSha256Hex(validGz)

        DownloadFileValidators.validateGzipAndSha256(validGz, sha)

        val wrongShaFailed = runCatching {
            DownloadFileValidators.validateGzipAndSha256(validGz, "0".repeat(64))
        }.isFailure
        assertTrue(wrongShaFailed)

        val htmlFile = tempFolder.newFile("error.gz")
        htmlFile.writeText("<!DOCTYPE html><html>404</html>")
        val htmlFailed = runCatching {
            DownloadFileValidators.validateGzipAndSha256(htmlFile, sha)
        }.isFailure
        assertTrue(htmlFailed)
    }

    @Test
    fun `AIFA snapshot imports atomically via ATTACH, skips unchanged version, and preserves live data on threshold failure`() =
        runBlocking {
            val (aifaGzV1, aifaUncompV1) = createAifaSnapshotGz(
                name = "aifa_v1",
                packages = listOf(
                    Triple("000367045", "000367", "10 BUSTINE"),
                    Triple("000367058", "000367", "20 BUSTINE"),
                    Triple("012745028", "012745", "20 COMPRESSE"),
                    Triple("020766022", "020766", "SCIROPPO 120 ML"),
                    Triple("042154017", "042154", "GEL 50 G")
                )
            )
            val shaV1 = DownloadFileValidators.computeSha256Hex(aifaGzV1)
            val manifestV1 = """
                {
                  "manifestVersion": 1,
                  "version": "2026.12",
                  "tag": "catalog-2026.12",
                  "generatedAt": "2026-12-26T18:00:00Z",
                  "aifa": {
                    "version": "2026.12",
                    "schemaVersion": 1,
                    "filename": "aifa_catalog_v1.sqlite.gz",
                    "url": "${server.url("/aifa_v1.sqlite.gz")}",
                    "sha256": "$shaV1",
                    "compressedBytes": ${aifaGzV1.length()},
                    "uncompressedBytes": $aifaUncompV1,
                    "recordCount": 5
                  }
                }
            """.trimIndent()

            server.enqueue(MockResponse().setResponseCode(200).setBody(manifestV1))
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(Buffer().write(aifaGzV1.readBytes()))
            )

            val repo = AifaCatalogRepositoryImpl(
                aifaMedicineDao = db.aifaMedicineDao(),
                catalogMetadataDao = db.catalogMetadataDao(),
                remoteDataSource = remoteDataSource,
                snapshotImporter = importer,
                ioDispatcher = Dispatchers.Unconfined
            )

            // 1. Initial import
            val firstSync = repo.syncCatalog()
            assertTrue("Expected success, got ${firstSync.exceptionOrNull()}", firstSync.isSuccess)
            assertEquals(5, firstSync.getOrNull())
            assertEquals("2026.12", repo.getCatalogVersion().first())

            val exact = repo.getMedicineByAic("012745028")
            assertNotNull(exact)
            assertEquals("FARMACO 012745", exact?.denominazione)
            assertEquals("PA 012745", exact?.principioAttivo)

            // Fallback to 6-digit prefix
            val prefixMatch = repo.getMedicineByAic("000367999")
            assertNotNull(prefixMatch)
            assertEquals("000367045", prefixMatch?.aic)

            // 2. Second sync with identical SHA-256 skips archive download completely
            server.enqueue(MockResponse().setResponseCode(200).setBody(manifestV1))
            val requestsBefore = server.requestCount
            val secondSync = repo.syncCatalog()
            assertTrue(secondSync.isSuccess)
            assertEquals(5, secondSync.getOrNull())
            assertEquals("Only manifest.json should be requested on skip", requestsBefore + 1, server.requestCount)

            // 3. Truncated snapshot (<80% of 5 records -> 1 record) fails and preserves previous 5 records
            val (aifaGzBad, aifaUncompBad) = createAifaSnapshotGz(
                name = "aifa_bad",
                packages = listOf(Triple("000367045", "000367", "10 BUSTINE"))
            )
            val shaBad = DownloadFileValidators.computeSha256Hex(aifaGzBad)
            val manifestBad = """
                {
                  "manifestVersion": 1,
                  "version": "2027.01",
                  "aifa": {
                    "version": "2027.01",
                    "schemaVersion": 1,
                    "filename": "aifa_catalog_v1.sqlite.gz",
                    "url": "${server.url("/aifa_bad.sqlite.gz")}",
                    "sha256": "$shaBad",
                    "compressedBytes": ${aifaGzBad.length()},
                    "uncompressedBytes": $aifaUncompBad,
                    "recordCount": 1
                  }
                }
            """.trimIndent()

            server.enqueue(MockResponse().setResponseCode(200).setBody(manifestBad))
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(Buffer().write(aifaGzBad.readBytes()))
            )

            val badSync = repo.syncCatalog()
            assertTrue(badSync.isFailure)
            assertEquals(5, db.aifaMedicineDao().countSync())
            assertEquals("2026.12", repo.getCatalogVersion().first())
        }

    @Test
    fun `RDM normalized snapshot imports manufacturers and CND lookup tables and supports JOIN search`() =
        runBlocking {
            val (rdmGz, rdmUncomp) = createRdmSnapshotGz("rdm_v1")
            val sha = DownloadFileValidators.computeSha256Hex(rdmGz)
            val manifest = """
                {
                  "manifestVersion": 1,
                  "version": "2026.12",
                  "rdm": {
                    "version": "2026.12",
                    "schemaVersion": 1,
                    "filename": "rdm_catalog_v1.sqlite.gz",
                    "url": "${server.url("/rdm_v1.sqlite.gz")}",
                    "sha256": "$sha",
                    "compressedBytes": ${rdmGz.length()},
                    "uncompressedBytes": $rdmUncomp,
                    "recordCount": 2
                  }
                }
            """.trimIndent()

            server.enqueue(MockResponse().setResponseCode(200).setBody(manifest))
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(Buffer().write(rdmGz.readBytes()))
            )

            val repo = MedicalDeviceRepositoryImpl(
                medicalDeviceDao = db.medicalDeviceDao(),
                catalogMetadataDao = db.catalogMetadataDao(),
                remoteDataSource = remoteDataSource,
                snapshotImporter = importer,
                ioDispatcher = Dispatchers.Unconfined
            )

            val result = repo.syncMedicalDevices()
            assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals(2, result.getOrNull())
            assertEquals("2026.12", repo.getDevicesVersion().first())

            val byId = repo.getDeviceByRdmId("1221")
            assertNotNull(byId)
            assertEquals("ACME MED S.P.A.", byId?.fabbricante)
            assertEquals("TERMOMETRI CLINICI", byId?.descrizioneCnd)
            assertTrue(byId?.isIscrittoRepertorio == true)

            val byManufacturer = repo.searchDevices("ACME MED")
            assertEquals(2, byManufacturer.size)
        }

    @Test
    fun `signed manifest succeeds with valid Ed25519 signature and rejects tampered or unsigned manifest`() =
        runBlocking {
            val spec = EdDSANamedCurveTable.getByName(EdDSANamedCurveTable.ED_25519)
            val privSpec = EdDSAPrivateKeySpec(ByteArray(32) { (it + 11).toByte() }, spec)
            val privKey = EdDSAPrivateKey(privSpec)
            val pubKey = EdDSAPublicKey(EdDSAPublicKeySpec(privSpec.a, spec))
            val pubKeyB64 = Base64.getEncoder().encodeToString(pubKey.abyte)

            fun sign(payload: String): String {
                val engine = EdDSAEngine(MessageDigest.getInstance(spec.hashAlgorithm))
                engine.initSign(privKey)
                engine.update(payload.toByteArray(StandardCharsets.UTF_8))
                return Base64.getEncoder().encodeToString(engine.sign()) + "\n"
            }

            val client = OkHttpClient()
            val signedRemote = CatalogSnapshotRemoteDataSource(
                cacheDir = tempFolder.newFolder("signed_cache"),
                okHttpClient = client,
                downloader = ResilientFileDownloader(client),
                gson = Gson(),
                manifestUrl = server.url("/manifest.json").toString(),
                manifestPublicKeyBase64 = pubKeyB64,
                allowInsecureUrlsForTesting = true
            )
            val repo = AifaCatalogRepositoryImpl(
                aifaMedicineDao = db.aifaMedicineDao(),
                catalogMetadataDao = db.catalogMetadataDao(),
                remoteDataSource = signedRemote,
                snapshotImporter = importer,
                ioDispatcher = Dispatchers.Unconfined
            )

            val (aifaGz, aifaUncomp) = createAifaSnapshotGz(
                name = "aifa_signed",
                packages = listOf(Triple("000367045", "000367", "10 BUSTINE"))
            )
            val sha = DownloadFileValidators.computeSha256Hex(aifaGz)
            val validManifest = """
                {
                  "manifestVersion": 1,
                  "version": "2026.12",
                  "aifa": {
                    "version": "2026.12",
                    "schemaVersion": 1,
                    "filename": "aifa_catalog_v1.sqlite.gz",
                    "url": "${server.url("/aifa_signed.sqlite.gz")}",
                    "sha256": "$sha",
                    "compressedBytes": ${aifaGz.length()},
                    "uncompressedBytes": $aifaUncomp,
                    "recordCount": 1
                  }
                }
            """.trimIndent()
            val validSig = sign(validManifest)

            // 1. Tampered manifest with original signature -> rejected before snapshot download
            val tamperedManifest = validManifest.replace("2026.12", "2099.99")
            server.enqueue(MockResponse().setResponseCode(200).setBody(tamperedManifest))
            server.enqueue(MockResponse().setResponseCode(200).setBody(validSig))
            val tamperedResult = repo.syncCatalog()
            assertTrue(tamperedResult.isFailure)
            assertEquals(0, db.aifaMedicineDao().countSync())

            // 2. Missing .sig file (HTTP 404) -> rejected
            server.enqueue(MockResponse().setResponseCode(200).setBody(validManifest))
            server.enqueue(MockResponse().setResponseCode(404))
            val missingSigResult = repo.syncCatalog()
            assertTrue(missingSigResult.isFailure)
            assertEquals(0, db.aifaMedicineDao().countSync())

            // 3. Valid manifest + valid signature -> imported cleanly
            server.enqueue(MockResponse().setResponseCode(200).setBody(validManifest))
            server.enqueue(MockResponse().setResponseCode(200).setBody(validSig))
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(aifaGz.readBytes())))
            val validResult = repo.syncCatalog()
            assertTrue("Expected success, got ${validResult.exceptionOrNull()}", validResult.isSuccess)
            assertEquals(1, validResult.getOrNull())
        }

    private fun createAifaSnapshotGz(
        name: String,
        packages: List<Triple<String, String, String>>
    ): Pair<File, Long> {
        val rawDbFile = tempFolder.newFile("$name.sqlite")
        rawDbFile.delete()
        SQLiteDatabase.openOrCreateDatabase(rawDbFile, null).use { sqlite ->
            sqlite.execSQL(
                """
                CREATE TABLE aifa_drugs (
                    codFarmaco TEXT NOT NULL PRIMARY KEY,
                    denominazione TEXT NOT NULL,
                    principioAttivo TEXT,
                    ditta TEXT,
                    codiceAtc TEXT,
                    linkBugiardino TEXT,
                    linkRcp TEXT
                )
                """.trimIndent()
            )
            sqlite.execSQL(
                """
                CREATE TABLE aifa_packages (
                    aic TEXT NOT NULL PRIMARY KEY,
                    codFarmaco TEXT NOT NULL,
                    descrizione TEXT NOT NULL,
                    forma TEXT,
                    statoAmministrativo TEXT,
                    fornitura TEXT
                )
                """.trimIndent()
            )
            sqlite.execSQL("CREATE TABLE snapshot_info (key TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)")

            val insertedDrugs = mutableSetOf<String>()
            for ((aic, codFarmaco, desc) in packages) {
                if (insertedDrugs.add(codFarmaco)) {
                    sqlite.execSQL(
                        "INSERT INTO aifa_drugs VALUES (?, ?, ?, ?, ?, ?, ?)",
                        arrayOf(
                            codFarmaco,
                            "FARMACO $codFarmaco",
                            "PA $codFarmaco",
                            "DITTA TEST",
                            "N02BE01",
                            "https://medicinali.aifa.gov.it/",
                            null
                        )
                    )
                }
                sqlite.execSQL(
                    "INSERT INTO aifa_packages VALUES (?, ?, ?, ?, ?, ?)",
                    arrayOf(aic, codFarmaco, desc, "Compresse", "Autorizzata", "OTC")
                )
            }
            sqlite.execSQL("INSERT INTO snapshot_info VALUES ('schema_version', '1')")
            sqlite.execSQL("INSERT INTO snapshot_info VALUES ('catalog_type', 'aifa')")
        }
        val uncompressedSize = rawDbFile.length()
        val gzFile = tempFolder.newFile("$name.sqlite.gz")
        GZIPOutputStream(FileOutputStream(gzFile)).use { out ->
            rawDbFile.inputStream().use { it.copyTo(out) }
        }
        return gzFile to uncompressedSize
    }

    private fun createRdmSnapshotGz(name: String): Pair<File, Long> {
        val rawDbFile = tempFolder.newFile("$name.sqlite")
        rawDbFile.delete()
        SQLiteDatabase.openOrCreateDatabase(rawDbFile, null).use { sqlite ->
            sqlite.execSQL("CREATE TABLE rdm_manufacturers (id INTEGER NOT NULL PRIMARY KEY, name TEXT NOT NULL UNIQUE)")
            sqlite.execSQL("CREATE TABLE rdm_cnd (classificazioneCnd TEXT NOT NULL PRIMARY KEY, descrizioneCnd TEXT)")
            sqlite.execSQL(
                """
                CREATE TABLE medical_devices (
                    rdmId TEXT NOT NULL PRIMARY KEY,
                    denominazioneCommerciale TEXT NOT NULL,
                    manufacturerId INTEGER,
                    cod_catalogo_fabbr_ass TEXT,
                    classificazioneCnd TEXT,
                    tipologiaDm TEXT,
                    isIscrittoRepertorio INTEGER NOT NULL
                )
                """.trimIndent()
            )
            sqlite.execSQL("CREATE TABLE snapshot_info (key TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)")

            sqlite.execSQL("INSERT INTO rdm_manufacturers VALUES (1, 'ACME MED S.P.A.')")
            sqlite.execSQL("INSERT INTO rdm_cnd VALUES ('V030101', 'TERMOMETRI CLINICI')")
            sqlite.execSQL(
                "INSERT INTO medical_devices VALUES ('1221', 'TERMOMETRO DIGITALE', 1, 'CAT-001', 'V030101', '1', 1)"
            )
            sqlite.execSQL(
                "INSERT INTO medical_devices VALUES ('1222', 'TERMOMETRO INFRAROSSI', 1, 'CAT-002', 'V030101', '1', 0)"
            )
            sqlite.execSQL("INSERT INTO snapshot_info VALUES ('schema_version', '1')")
            sqlite.execSQL("INSERT INTO snapshot_info VALUES ('catalog_type', 'rdm')")
        }
        val uncompressedSize = rawDbFile.length()
        val gzFile = tempFolder.newFile("$name.sqlite.gz")
        GZIPOutputStream(FileOutputStream(gzFile)).use { out ->
            rawDbFile.inputStream().use { it.copyTo(out) }
        }
        return gzFile to uncompressedSize
    }
}
