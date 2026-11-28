package eu.frigo.farmafacile.data.remote.aifa

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.frigo.farmafacile.data.remote.DownloadFileValidators
import eu.frigo.farmafacile.data.remote.HttpStatusException
import eu.frigo.farmafacile.data.remote.ResilientFileDownloader
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MedicalDeviceRemoteDataSource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloader: ResilientFileDownloader,
    private val okHttpClient: OkHttpClient
) {
    companion object {
        const val DATASET_INDEX_URL = "https://www.dati.salute.gov.it/dati/dettaglioDataset.jsp?menu=dati&idPag=96"
        const val FALLBACK_DISPOSITIVI_MEDICI_ZIP_URL =
            "https://www.dati.salute.gov.it/sites/default/files/opendata/DISPO_RDM_1_20260824_csv.zip"
        const val TEMP_FILE_NAME = "dispositivi_medici.zip"

        private val RDM_ZIP_REGEX = Regex(
            """https?://[^"'\s<>]+DISPO_RDM_1_(\d{8})_csv\.zip""",
            RegexOption.IGNORE_CASE
        )
        private val RDM_RELATIVE_REGEX = Regex(
            """/sites/default/files/opendata/DISPO_RDM_1_(\d{8})_csv\.zip""",
            RegexOption.IGNORE_CASE
        )

        /**
         * Pure helper extracting the most recent RDM ZIP URL from the Ministero della Salute dataset page.
         */
        fun extractLatestRdmZipUrl(html: String): String? {
            val absoluteMatches = RDM_ZIP_REGEX.findAll(html)
                .map { it.groupValues[1] to it.value }
                .toList()
            if (absoluteMatches.isNotEmpty()) {
                return absoluteMatches.maxByOrNull { it.first }?.second
            }
            val relativeMatches = RDM_RELATIVE_REGEX.findAll(html)
                .map { it.groupValues[1] to "https://www.dati.salute.gov.it${it.value}" }
                .toList()
            return relativeMatches.maxByOrNull { it.first }?.second
        }
    }

    /**
     * Resolves the latest available RDM ZIP URL from the OpenData portal, falling back to the
     * last known snapshot URL if the index page cannot be parsed.
     */
    private fun resolveDownloadUrl(): String {
        return runCatching {
            val request = Request.Builder()
                .url(DATASET_INDEX_URL)
                .header("User-Agent", "FarmaFacile-Android/1.0")
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val body = response.body?.string() ?: return@runCatching null
                extractLatestRdmZipUrl(body)
            }
        }.getOrNull() ?: FALLBACK_DISPOSITIVI_MEDICI_ZIP_URL
    }

    /**
     * Downloads and validates the official Medical Devices ZIP dataset to a temporary cache file.
     */
    suspend fun downloadMedicalDevicesZipFile(
        onProgress: ((bytesDownloaded: Long, totalBytes: Long) -> Unit)? = null
    ): File {
        val tempFile = File(context.cacheDir, TEMP_FILE_NAME)
        val url = resolveDownloadUrl()
        return try {
            downloader.downloadFileWithResume(
                url = url,
                destinationFile = tempFile,
                validator = DownloadFileValidators::validateZipMagicBytes,
                onProgress = onProgress
            )
        } catch (e: HttpStatusException) {
            if (e.code == 404) {
                throw IOException(
                    "Archivio Dispositivi Medici non trovato sul portale del Ministero della Salute (HTTP 404). " +
                        "Il file open data potrebbe essere stato spostato o rinominato.",
                    e
                )
            }
            throw e
        }
    }
}
