package eu.frigo.farmafacile.data.local

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class LocalLeafletStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `imports valid PDF with %PDF- magic bytes and resolves safely`() {
        val leafletsDir = File(tempFolder.root, "leaflets")
        val validPdfBytes = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF".toByteArray()

        val fileName = LocalLeafletStorage.importPdfToDir(ByteArrayInputStream(validPdfBytes), leafletsDir)
        assertTrue(fileName.endsWith(".pdf"))

        val resolved = LocalLeafletStorage.resolveSafeFile(leafletsDir, fileName)
        assertNotNull(resolved)
        assertTrue(resolved!!.exists())
    }

    @Test
    fun `rejects non-PDF files missing %PDF- header`() {
        val leafletsDir = File(tempFolder.root, "leaflets")
        val htmlBytes = "<html><body>Not a PDF</body></html>".toByteArray()

        var caught: Throwable? = null
        try {
            LocalLeafletStorage.importPdfToDir(ByteArrayInputStream(htmlBytes), leafletsDir)
        } catch (t: Throwable) {
            caught = t
        }
        assertTrue(caught is IOException)
    }

    @Test
    fun `blocks path traversal attempts when resolving stored leaflet filename`() {
        val leafletsDir = File(tempFolder.root, "leaflets").apply { mkdirs() }
        File(tempFolder.root, "secret.pdf").writeText("%PDF-1.4 secret")

        assertNull(LocalLeafletStorage.resolveSafeFile(leafletsDir, "../secret.pdf"))
        assertNull(LocalLeafletStorage.resolveSafeFile(leafletsDir, "/etc/passwd"))
        assertNull(LocalLeafletStorage.resolveSafeFile(leafletsDir, "..\\secret.pdf"))
        assertNull(LocalLeafletStorage.resolveSafeFile(leafletsDir, "nested/file.pdf"))
    }
}
