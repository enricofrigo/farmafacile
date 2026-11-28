package eu.frigo.farmafacile.data.repository

import eu.frigo.farmafacile.data.local.aifa.AifaMedicineDao
import eu.frigo.farmafacile.data.local.aifa.CatalogMetadataDao
import eu.frigo.farmafacile.data.remote.DownloadFileValidators
import eu.frigo.farmafacile.data.remote.aifa.AifaCsvStreamingParser
import eu.frigo.farmafacile.data.remote.aifa.AifaRemoteDataSource
import eu.frigo.farmafacile.data.remote.aifa.MedicalDeviceRemoteDataSource
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.charset.StandardCharsets

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogImportResilienceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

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

    @Test(expected = IOException::class)
    fun `validateCsvNotHtml rejects HTML error pages`() {
        val file = tempFolder.newFile("error.csv")
        file.writeText("<!DOCTYPE html><html><body>Maintenance</body></html>")
        DownloadFileValidators.validateCsvNotHtml(file)
    }

    @Test
    fun `validateZipMagicBytes accepts valid ZIP header and rejects non-ZIP`() {
        val zipFile = tempFolder.newFile("valid.zip")
        zipFile.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x00))
        DownloadFileValidators.validateZipMagicBytes(zipFile)

        val badFile = tempFolder.newFile("not_a_zip.zip")
        badFile.writeText("<html>404 Not Found</html>")
        val failed = runCatching { DownloadFileValidators.validateZipMagicBytes(badFile) }.isFailure
        assertTrue(failed)
    }

    @Test
    fun `extractLatestRdmZipUrl picks newest dated archive from HTML`() {
        val html = """
            <a href="/sites/default/files/opendata/DISPO_RDM_1_20260115_csv.zip">Old</a>
            <a href="/sites/default/files/opendata/DISPO_RDM_1_20261120_csv.zip">Latest</a>
            <a href="/sites/default/files/opendata/DISPO_RDM_1_20260824_csv.zip">Mid</a>
        """.trimIndent()

        assertEquals(
            "https://www.dati.salute.gov.it/sites/default/files/opendata/DISPO_RDM_1_20261120_csv.zip",
            MedicalDeviceRemoteDataSource.extractLatestRdmZipUrl(html)
        )
    }

    @Test
    fun `syncCatalog preserves live catalog and skips metadata update when import falls below threshold`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val aifaDao = mockk<AifaMedicineDao>(relaxed = true)
        val metadataDao = mockk<CatalogMetadataDao>(relaxed = true)
        val remoteDataSource = mockk<AifaRemoteDataSource>()

        val csvFile = tempFolder.newFile("truncated_aifa.csv")
        csvFile.writeText(
            "\"CODICE_AIC\";\"DENOMINAZIONE\"\n\"000367045\";\"TISANA KELEMATA\"\n",
            StandardCharsets.UTF_8
        )

        coEvery { remoteDataSource.downloadAifaCsvFile(any()) } returns csvFile
        coEvery { aifaDao.countSync() } returns 100 // existing catalog has 100 records, file has only 1

        val repo = AifaCatalogRepositoryImpl(
            aifaMedicineDao = aifaDao,
            catalogMetadataDao = metadataDao,
            remoteDataSource = remoteDataSource,
            csvParser = AifaCsvStreamingParser(),
            ioDispatcher = dispatcher
        )

        val result = repo.syncCatalog()

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { aifaDao.swapStagingToLive() }
        coVerify(exactly = 0) { aifaDao.clearCatalog() }
        coVerify(exactly = 0) { metadataDao.setMetadata(any()) }
        coVerify(atLeast = 2) { aifaDao.clearStaging() } // once before import, once on rollback
    }
}
