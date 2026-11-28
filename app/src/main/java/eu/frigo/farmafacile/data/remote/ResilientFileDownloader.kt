package eu.frigo.farmafacile.data.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class HttpStatusException(val code: Int, message: String) : IOException(message)

/**
 * Basic structural validators to reject HTML error pages or corrupted downloads before DB import.
 */
object DownloadFileValidators {
    fun validateCsvNotHtml(file: File) {
        if (!file.exists() || file.length() == 0L) {
            throw IOException("File CSV vuoto o inesistente")
        }
        val headerSample = ByteArray(512)
        val read = FileInputStream(file).use { it.read(headerSample) }
        if (read <= 0) throw IOException("File CSV vuoto")
        val prefix = String(headerSample, 0, read, StandardCharsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n').lowercase()
        if (prefix.startsWith("<!doctype html") || prefix.startsWith("<html") || prefix.startsWith("<head")) {
            throw IOException("Il server ha restituito una pagina HTML invece del file CSV atteso")
        }
    }

    fun validateZipMagicBytes(file: File) {
        if (!file.exists() || file.length() < 4L) {
            throw IOException("File ZIP vuoto o incompleto")
        }
        val magic = ByteArray(4)
        val read = FileInputStream(file).use { it.read(magic) }
        val isZip = read == 4 &&
            magic[0] == 0x50.toByte() && // 'P'
            magic[1] == 0x4B.toByte() && // 'K'
            (magic[2] == 0x03.toByte() || magic[2] == 0x05.toByte() || magic[2] == 0x07.toByte())
        if (!isZip) {
            throw IOException("Il file scaricato non è un archivio ZIP valido")
        }
    }
}

/**
 * Resilient, coroutine-cancellable file downloader designed for large government datasets (50-100MB).
 *
 * - Downloads into a temporary `.part` file, clearing stale residues at the start of each sync.
 * - Uses `Range` + `If-Range` (ETag / Last-Modified) on intra-sync retries.
 * - Validates HTTP 416 against `Content-Range` rather than blindly trusting a stale file.
 * - Fails fast on non-retryable 4xx errors (e.g. 404).
 * - Validates the completed `.part` file before atomically renaming it to [destinationFile].
 */
@Singleton
class ResilientFileDownloader @Inject constructor(
    @Named("BulkDownloadClient") private val okHttpClient: OkHttpClient
) {
    companion object {
        private const val BUFFER_SIZE = 65536 // 64 KB
        private const val MAX_RETRIES = 5
        private const val INITIAL_RETRY_DELAY_MS = 1500L
    }

    suspend fun downloadFileWithResume(
        url: String,
        destinationFile: File,
        validator: ((File) -> Unit)? = null,
        onProgress: ((bytesDownloaded: Long, totalBytes: Long) -> Unit)? = null
    ): File {
        destinationFile.parentFile?.mkdirs()
        val partFile = File(destinationFile.parentFile, "${destinationFile.name}.part")

        // Always start a fresh sync cleanly so stale residues from killed processes are never reused
        if (destinationFile.exists()) destinationFile.delete()
        if (partFile.exists()) partFile.delete()

        var attempts = 0
        var isComplete = false
        var validatorToken: String? = null // ETag or Last-Modified for If-Range

        try {
            while (!isComplete && attempts < MAX_RETRIES) {
                coroutineContext.ensureActive()
                attempts++
                val existingLength = if (partFile.exists()) partFile.length() else 0L

                try {
                    val requestBuilder = Request.Builder()
                        .url(url)
                        .header("User-Agent", "FarmaFacile-Android/1.0 (Mobile; ResilientClient)")
                        .header("Accept", "*/*")

                    if (existingLength > 0L) {
                        requestBuilder.header("Range", "bytes=$existingLength-")
                        validatorToken?.let { requestBuilder.header("If-Range", it) }
                    }

                    okHttpClient.newCall(requestBuilder.build()).awaitResponse().use { response ->
                        val responseCode = response.code
                        val responseBody = response.body
                        validatorToken = response.header("ETag") ?: response.header("Last-Modified") ?: validatorToken

                        when (responseCode) {
                            200 -> {
                                val body = responseBody ?: throw IOException("Empty response body (HTTP 200)")
                                val totalBytes = body.contentLength()
                                FileOutputStream(partFile, false).use { outputStream ->
                                    streamToDisk(body.byteStream(), outputStream, 0L, totalBytes, onProgress)
                                }
                                if (totalBytes > 0L && partFile.length() != totalBytes) {
                                    throw IOException("Download troncato: ricevuti ${partFile.length()} di $totalBytes byte")
                                }
                                isComplete = true
                            }

                            206 -> {
                                val body = responseBody ?: throw IOException("Empty response body (HTTP 206)")
                                val contentRangeHeader = response.header("Content-Range")
                                val totalBytes = contentRangeHeader?.substringAfterLast("/")?.toLongOrNull()
                                    ?: (existingLength + body.contentLength())

                                FileOutputStream(partFile, true).use { outputStream ->
                                    streamToDisk(body.byteStream(), outputStream, existingLength, totalBytes, onProgress)
                                }
                                if (totalBytes > 0L && partFile.length() != totalBytes) {
                                    throw IOException("Resume incompleto: ${partFile.length()} di $totalBytes byte")
                                }
                                isComplete = true
                            }

                            416 -> {
                                val expectedTotal = response.header("Content-Range")
                                    ?.substringAfterLast("/")
                                    ?.toLongOrNull()
                                if (expectedTotal != null && expectedTotal > 0L && existingLength == expectedTotal) {
                                    isComplete = true
                                } else {
                                    // Local .part size does not match server: discard and restart from byte 0
                                    partFile.delete()
                                    validatorToken = null
                                    throw IOException("HTTP 416 con dimensione non coerente (locale=$existingLength, atteso=$expectedTotal)")
                                }
                            }

                            in 400..499 -> {
                                // Non-retryable client error (except 408 Request Timeout and 429 Too Many Requests)
                                if (responseCode == 408 || responseCode == 429) {
                                    throw IOException("HTTP $responseCode temporaneo dal server")
                                }
                                throw HttpStatusException(
                                    responseCode,
                                    "Risorsa non disponibile sul server (HTTP $responseCode)"
                                )
                            }

                            else -> {
                                throw IOException("Risposta HTTP inattesa dal server: $responseCode")
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HttpStatusException) {
                    throw e
                } catch (e: Exception) {
                    if (attempts >= MAX_RETRIES) {
                        throw IOException("Download fallito dopo $MAX_RETRIES tentativi: ${e.message}", e)
                    }
                    delay(INITIAL_RETRY_DELAY_MS * attempts)
                }
            }

            if (!isComplete) {
                throw IOException("Download incompleto per $url")
            }

            validator?.invoke(partFile)

            if (!partFile.renameTo(destinationFile)) {
                partFile.copyTo(destinationFile, overwrite = true)
                partFile.delete()
            }

            return destinationFile
        } catch (e: Exception) {
            partFile.delete()
            destinationFile.delete()
            throw e
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resume(response)
                } else {
                    response.close()
                }
            }
        })
    }

    private suspend fun streamToDisk(
        input: InputStream,
        output: FileOutputStream,
        startOffset: Long,
        totalBytes: Long,
        onProgress: ((bytesDownloaded: Long, totalBytes: Long) -> Unit)?
    ) {
        val buffer = ByteArray(BUFFER_SIZE)
        var totalBytesRead = startOffset
        var bytesRead: Int

        input.use { inStream ->
            while (inStream.read(buffer).also { bytesRead = it } != -1) {
                coroutineContext.ensureActive()
                output.write(buffer, 0, bytesRead)
                totalBytesRead += bytesRead
                onProgress?.invoke(totalBytesRead, totalBytes)
            }
            output.flush()
        }
    }
}
