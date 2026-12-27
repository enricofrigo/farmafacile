package eu.frigo.farmafacile.data.remote.catalog

import android.content.Context
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.frigo.farmafacile.BuildConfig
import eu.frigo.farmafacile.data.remote.DownloadFileValidators
import eu.frigo.farmafacile.data.remote.HttpStatusException
import eu.frigo.farmafacile.data.remote.ResilientFileDownloader
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Fetches the pre-processed catalog manifest, verifies its optional/configured Ed25519 detached
 * signature (`manifest.json.sig`), and downloads SHA-256 verified GZIP SQLite snapshots
 * from GitHub Releases (`enricofrigo/farmafacile-catalog`).
 */
@Singleton
class CatalogSnapshotRemoteDataSource internal constructor(
    private val cacheDir: File,
    private val okHttpClient: OkHttpClient,
    private val downloader: ResilientFileDownloader,
    private val gson: Gson,
    private val manifestUrl: String,
    private val manifestPublicKeyBase64: String,
    private val allowInsecureUrlsForTesting: Boolean
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
        downloader: ResilientFileDownloader,
        gson: Gson
    ) : this(
        cacheDir = context.cacheDir,
        okHttpClient = okHttpClient,
        downloader = downloader,
        gson = gson,
        manifestUrl = DEFAULT_MANIFEST_URL,
        manifestPublicKeyBase64 = BuildConfig.CATALOG_SIGNING_PUBLIC_KEY_B64,
        allowInsecureUrlsForTesting = false
    )

    companion object {
        const val DEFAULT_MANIFEST_URL =
            "https://github.com/enricofrigo/farmafacile-catalog/releases/latest/download/manifest.json"
        const val SUPPORTED_MANIFEST_VERSION = 1
        private const val USER_AGENT = "FarmaFacile-Android/1.0 (CatalogClient)"
    }

    suspend fun fetchManifest(): CatalogManifestDto {
        validateDownloadUrl(manifestUrl)
        val manifestBytes = fetchRawBytes(
            url = manifestUrl,
            accept = "application/json",
            errorLabel = "il manifest dei cataloghi"
        )
        if (manifestBytes.isEmpty()) {
            throw IOException("Manifest dei cataloghi vuoto")
        }

        if (manifestPublicKeyBase64.isNotBlank()) {
            val signatureUrl = "$manifestUrl.sig"
            validateDownloadUrl(signatureUrl)
            val signatureBytes = fetchRawBytes(
                url = signatureUrl,
                accept = "text/plain",
                errorLabel = "la firma del manifest (manifest.json.sig)"
            )
            val signatureBase64 = String(signatureBytes, StandardCharsets.UTF_8).trim()
            CatalogManifestVerifier.verifyOrThrow(
                manifestBytes = manifestBytes,
                signatureBase64 = signatureBase64,
                publicKeyBase64 = manifestPublicKeyBase64
            )
        }

        val bodyString = String(manifestBytes, StandardCharsets.UTF_8)
        val manifest = runCatching { gson.fromJson(bodyString, CatalogManifestDto::class.java) }
            .getOrElse { throw IOException("Manifest dei cataloghi JSON non valido: ${it.message}", it) }
            ?: throw IOException("Manifest dei cataloghi nullo")

        if (manifest.manifestVersion != SUPPORTED_MANIFEST_VERSION) {
            throw IOException(
                "Versione del manifest catalogo (${manifest.manifestVersion}) non supportata da questa versione dell'app. " +
                    "Aggiorna FarmaFacile per scaricare il nuovo catalogo."
            )
        }
        return manifest
    }

    suspend fun downloadSnapshotArchive(
        artifact: CatalogArtifactDto,
        catalogKey: String,
        onProgress: ((bytesDownloaded: Long, totalBytes: Long) -> Unit)? = null
    ): File {
        validateDownloadUrl(artifact.url)
        val tempFile = File(cacheDir, "catalog_${catalogKey}_snapshot.sqlite.gz")
        return downloader.downloadFileWithResume(
            url = artifact.url,
            destinationFile = tempFile,
            validator = { downloaded ->
                DownloadFileValidators.validateGzipAndSha256(downloaded, artifact.sha256)
            },
            onProgress = onProgress
        )
    }

    private suspend fun fetchRawBytes(
        url: String,
        accept: String,
        errorLabel: String
    ): ByteArray {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", accept)
            .build()

        return okHttpClient.newCall(request).awaitResponse().use { response ->
            if (!response.isSuccessful) {
                throw HttpStatusException(
                    response.code,
                    "Impossibile scaricare $errorLabel (HTTP ${response.code})"
                )
            }
            response.body?.bytes()
                ?: throw IOException("Risposta vuota durante il download di $errorLabel")
        }
    }

    private fun validateDownloadUrl(url: String) {
        val parsed = url.toHttpUrlOrNull()
            ?: throw IOException("URL catalogo non valido: $url")
        if (!allowInsecureUrlsForTesting && !parsed.isHttps) {
            throw IOException("URL catalogo non sicuro (richiesto HTTPS): $url")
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
}
