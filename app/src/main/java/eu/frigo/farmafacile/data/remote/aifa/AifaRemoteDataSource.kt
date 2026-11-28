package eu.frigo.farmafacile.data.remote.aifa

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.frigo.farmafacile.data.remote.DownloadFileValidators
import eu.frigo.farmafacile.data.remote.ResilientFileDownloader
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AifaRemoteDataSource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloader: ResilientFileDownloader
) {
    companion object {
        const val AIFA_CONFEZIONI_FORNITURA_URL = "https://drive.aifa.gov.it/farmaci/confezioni_fornitura.csv"
        const val TEMP_FILE_NAME = "aifa_confezioni.csv"
    }

    /**
     * Downloads and validates the AIFA dataset to a temporary cache file.
     */
    suspend fun downloadAifaCsvFile(
        onProgress: ((bytesDownloaded: Long, totalBytes: Long) -> Unit)? = null
    ): File {
        val tempFile = File(context.cacheDir, TEMP_FILE_NAME)
        return downloader.downloadFileWithResume(
            url = AIFA_CONFEZIONI_FORNITURA_URL,
            destinationFile = tempFile,
            validator = DownloadFileValidators::validateCsvNotHtml,
            onProgress = onProgress
        )
    }
}
