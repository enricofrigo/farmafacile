package eu.frigo.farmafacile.data.remote

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ResilientFileDownloaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var downloader: ResilientFileDownloader

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        downloader = ResilientFileDownloader(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `downloads valid CSV with HTTP 200 and cleans up part file`() = runTest {
        val csvBody = "codice_aic;denominazione\n000367045;TACHIPIRINA\n"
        server.enqueue(MockResponse().setResponseCode(200).setBody(csvBody))

        val dest = File(tempFolder.root, "aifa.csv")
        val result = downloader.downloadFileWithResume(
            url = server.url("/aifa.csv").toString(),
            destinationFile = dest,
            validator = DownloadFileValidators::validateCsvNotHtml
        )

        assertTrue(result.exists())
        assertEquals(csvBody, result.readText())
        assertFalse(File(tempFolder.root, "aifa.csv.part").exists())
    }

    @Test
    fun `rejects HTML error page returned with HTTP 200 and cleans temp files`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("<!DOCTYPE html><html><body>Manutenzione</body></html>")
        )

        val dest = File(tempFolder.root, "aifa.csv")
        var caught: Throwable? = null
        try {
            downloader.downloadFileWithResume(
                url = server.url("/aifa.csv").toString(),
                destinationFile = dest,
                validator = DownloadFileValidators::validateCsvNotHtml
            )
        } catch (t: Throwable) {
            caught = t
        }

        assertTrue(caught is IOException)
        assertFalse(dest.exists())
        assertFalse(File(tempFolder.root, "aifa.csv.part").exists())
    }

    @Test
    fun `fails fast on HTTP 404 without retrying`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setBody("Not Found"))

        val dest = File(tempFolder.root, "rdm.zip")
        var caught: Throwable? = null
        try {
            downloader.downloadFileWithResume(
                url = server.url("/rdm.zip").toString(),
                destinationFile = dest,
                validator = DownloadFileValidators::validateZipMagicBytes
            )
        } catch (t: Throwable) {
            caught = t
        }

        assertTrue(caught is HttpStatusException)
        assertEquals(404, (caught as HttpStatusException).code)
        assertEquals(1, server.requestCount)
        assertFalse(dest.exists())
    }

    @Test
    fun `resumes truncated response using Range and If-Range headers`() = runTest {
        val fullPayload = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x11, 0x22, 0x33, 0x44)
        // First response advertises 8 bytes but sends only 4 bytes -> triggers retry with Range: bytes=4-
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(Buffer().write(fullPayload, 0, 4))
                .setHeader("ETag", "\"zip-v1\"")
                .setHeader("Content-Length", fullPayload.size)
        )
        // Second response serves remaining 4 bytes with HTTP 206
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .addHeader("ETag", "\"zip-v1\"")
                .addHeader("Content-Range", "bytes 4-7/8")
                .setBody(Buffer().write(fullPayload, 4, 4))
        )

        val dest = File(tempFolder.root, "rdm.zip")
        val result = downloader.downloadFileWithResume(
            url = server.url("/rdm.zip").toString(),
            destinationFile = dest,
            validator = DownloadFileValidators::validateZipMagicBytes
        )

        assertTrue(result.exists())
        assertEquals(fullPayload.toList(), result.readBytes().toList())
        assertEquals(2, server.requestCount)
        val firstReq = server.takeRequest()
        val secondReq = server.takeRequest()
        assertEquals(null, firstReq.getHeader("Range"))
        assertEquals("bytes=4-", secondReq.getHeader("Range"))
        assertEquals("\"zip-v1\"", secondReq.getHeader("If-Range"))
    }
}
