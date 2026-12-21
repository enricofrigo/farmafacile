package eu.frigo.farmafacile.data.local

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Secure local storage for offline PDF package leaflets (bugiardini).
 *
 * Enforces:
 * - Strict `%PDF-` magic-bytes validation
 * - 15 MB maximum file size
 * - UUID-only sanitized filenames strictly contained inside `filesDir/leaflets/` (prevents path traversal)
 */
@Singleton
class LocalLeafletStorage @Inject constructor(
    @ApplicationContext context: Context
) {
    private val leafletsDir: File = File(context.filesDir, LEAFLETS_DIR_NAME)

    companion object {
        const val LEAFLETS_DIR_NAME = "leaflets"
        const val MAX_PDF_BYTES: Long = 15L * 1024L * 1024L // 15 MB
        private val PDF_MAGIC = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D) // "%PDF-"
        private val SAFE_FILENAME_REGEX = Regex("^[a-zA-Z0-9_-]+\\.pdf$")

        /**
         * Validates and copies a PDF [InputStream] into [leafletsDir] under a fresh UUID filename.
         */
        fun importPdfToDir(inputStream: InputStream, leafletsDir: File): String {
            if (!leafletsDir.exists() && !leafletsDir.mkdirs()) {
                throw IOException("Impossibile creare la cartella dei bugiardini locali")
            }

            val fileName = "${UUID.randomUUID()}.pdf"
            val targetFile = File(leafletsDir, fileName)
            val tempFile = File(leafletsDir, "$fileName.tmp")

            try {
                inputStream.use { input ->
                    val header = ByteArray(PDF_MAGIC.size)
                    val headerRead = readFully(input, header)
                    if (headerRead < PDF_MAGIC.size || !header.contentEquals(PDF_MAGIC)) {
                        throw IOException("Il file selezionato non è un PDF valido (firma %PDF- mancante)")
                    }

                    var totalBytes = headerRead.toLong()
                    val buffer = ByteArray(8192)

                    FileOutputStream(tempFile).use { output ->
                        output.write(header, 0, headerRead)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            totalBytes += read
                            if (totalBytes > MAX_PDF_BYTES) {
                                throw IOException("Il PDF supera il limite massimo consentito di 15 MB")
                            }
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                    }
                }

                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                return fileName
            } catch (e: Exception) {
                tempFile.delete()
                targetFile.delete()
                throw e
            }
        }

        /**
         * Safely resolves a stored leaflet filename inside [leafletsDir], rejecting any path traversal.
         */
        fun resolveSafeFile(leafletsDir: File, storedFileName: String?): File? {
            if (storedFileName.isNullOrBlank()) return null
            if (!SAFE_FILENAME_REGEX.matches(storedFileName)) return null
            val candidate = File(leafletsDir, storedFileName)
            val rootCanonical = runCatching { leafletsDir.canonicalFile }.getOrNull() ?: return null
            val fileCanonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
            if (fileCanonical.parentFile != rootCanonical) return null
            return if (fileCanonical.exists() && fileCanonical.isFile) fileCanonical else null
        }

        private fun readFully(input: InputStream, dest: ByteArray): Int {
            var offset = 0
            while (offset < dest.size) {
                val read = input.read(dest, offset, dest.size - offset)
                if (read == -1) break
                offset += read
            }
            return offset
        }
    }

    fun importPdfFromUri(context: Context, uri: Uri): Result<String> = runCatching {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Impossibile aprire il file selezionato")
        importPdfToDir(stream, leafletsDir)
    }

    fun resolveFile(storedFileName: String?): File? = resolveSafeFile(leafletsDir, storedFileName)

    fun deleteLeaflet(storedFileName: String?): Boolean {
        val file = resolveFile(storedFileName) ?: return false
        return file.delete()
    }
}
