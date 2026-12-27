package eu.frigo.farmafacile.data.repository

import eu.frigo.farmafacile.data.local.aifa.AifaCatalogDatabase
import eu.frigo.farmafacile.data.local.aifa.CatalogMetadataDao
import eu.frigo.farmafacile.data.local.aifa.CatalogMetadataEntity
import eu.frigo.farmafacile.data.local.aifa.MedicalDeviceDao
import eu.frigo.farmafacile.data.local.aifa.SqliteSnapshotImporter
import eu.frigo.farmafacile.data.remote.catalog.CatalogSnapshotRemoteDataSource
import eu.frigo.farmafacile.di.IoDispatcher
import eu.frigo.farmafacile.domain.model.MedicalDevice
import eu.frigo.farmafacile.domain.model.SyncProgress
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MedicalDeviceRepositoryImpl @Inject constructor(
    private val medicalDeviceDao: MedicalDeviceDao,
    private val catalogMetadataDao: CatalogMetadataDao,
    private val remoteDataSource: CatalogSnapshotRemoteDataSource,
    private val snapshotImporter: SqliteSnapshotImporter,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : MedicalDeviceRepository {

    companion object {
        const val METADATA_KEY_DEVICES_LAST_UPDATED = "devices_last_updated"
        const val DEFAULT_OUTDATED_DAYS = 100L
    }

    override suspend fun getDeviceByRdmId(rdmId: String): MedicalDevice? = withContext(ioDispatcher) {
        medicalDeviceDao.getByRdmId(rdmId.trim())?.toDomain()
    }

    override suspend fun getDeviceByCatalogCode(catalogCode: String): MedicalDevice? = withContext(ioDispatcher) {
        val trimmed = catalogCode.trim()
        if (trimmed.isBlank()) return@withContext null
        medicalDeviceDao.getByCatalogCode(trimmed)?.toDomain()
    }

    override suspend fun findDeviceByCodeOrGtin(code: String): MedicalDevice? = withContext(ioDispatcher) {
        val trimmed = code.trim()
        val cleanCode = trimmed.replace(" ", "").replace("-", "").replace("/", "").replace(".", "")
        if (trimmed.isBlank() || cleanCode.isBlank()) return@withContext null

        val byCat = medicalDeviceDao.getByCatalogCode(trimmed)?.toDomain()
        if (byCat != null) return@withContext byCat

        medicalDeviceDao.findByCode(trimmed, cleanCode)?.toDomain()
    }

    override suspend fun searchDevices(query: String, limit: Int): List<MedicalDevice> = withContext(ioDispatcher) {
        medicalDeviceDao.searchDevices(query.trim(), limit).map { it.toDomain() }
    }

    override fun getDevicesTotalCount(): Flow<Int> {
        return medicalDeviceDao.count()
    }

    override fun getDevicesLastUpdatedTimestamp(): Flow<Long?> {
        return catalogMetadataDao.getMetadata(METADATA_KEY_DEVICES_LAST_UPDATED).map { it?.timestamp }
    }

    override fun getDevicesVersion(): Flow<String?> {
        return catalogMetadataDao.getMetadata(METADATA_KEY_DEVICES_LAST_UPDATED).map { it?.version }
    }

    override suspend fun syncMedicalDevices(onProgress: ((progress: SyncProgress) -> Unit)?): Result<Int> = withContext(ioDispatcher) {
        runCatching {
            onProgress?.invoke(SyncProgress.Verifying())
            val manifest = remoteDataSource.fetchManifest()
            val artifact = manifest.rdm
                ?: throw IOException("Il manifest non contiene lo snapshot del catalogo Dispositivi Medici")

            if (artifact.schemaVersion != AifaCatalogDatabase.RDM_SNAPSHOT_SCHEMA_VERSION) {
                throw IOException(
                    "Schema catalogo Dispositivi Medici v${artifact.schemaVersion} non supportato " +
                        "(atteso v${AifaCatalogDatabase.RDM_SNAPSHOT_SCHEMA_VERSION}). Aggiorna l'app."
                )
            }

            val previousCount = medicalDeviceDao.countSync()
            val currentMeta = catalogMetadataDao.getMetadataSync(METADATA_KEY_DEVICES_LAST_UPDATED)
            if (previousCount > 0 && currentMeta?.sha256.equals(artifact.sha256, ignoreCase = true)) {
                catalogMetadataDao.setMetadata(
                    CatalogMetadataEntity(
                        key = METADATA_KEY_DEVICES_LAST_UPDATED,
                        timestamp = System.currentTimeMillis(),
                        count = previousCount,
                        version = artifact.version.takeIf { it.isNotBlank() } ?: currentMeta?.version,
                        sha256 = artifact.sha256.lowercase()
                    )
                )
                return@runCatching previousCount
            }

            var downloadedArchive: File? = null
            try {
                downloadedArchive = remoteDataSource.downloadSnapshotArchive(
                    artifact = artifact,
                    catalogKey = "rdm"
                ) { downloaded, total ->
                    val effectiveTotal = if (total > 0L) total else artifact.compressedBytes
                    onProgress?.invoke(SyncProgress.Downloading(downloaded, effectiveTotal))
                }

                onProgress?.invoke(SyncProgress.Verifying(artifact.recordCount.takeIf { it > 0 }))
                val importedCount = snapshotImporter.importRdmSnapshot(
                    gzipFile = downloadedArchive,
                    artifact = artifact,
                    metadataKey = METADATA_KEY_DEVICES_LAST_UPDATED,
                    previousCount = previousCount
                ) { imported, total ->
                    onProgress?.invoke(SyncProgress.Importing(imported, total))
                }
                importedCount
            } finally {
                downloadedArchive?.delete()
            }
        }
    }

    override suspend fun isDevicesOutdated(maxAgeDays: Long): Boolean = withContext(ioDispatcher) {
        val metadata = catalogMetadataDao.getMetadataSync(METADATA_KEY_DEVICES_LAST_UPDATED)
        if (metadata == null) return@withContext true
        val ageMillis = System.currentTimeMillis() - metadata.timestamp
        val maxAgeMillis = TimeUnit.DAYS.toMillis(maxAgeDays)
        ageMillis > maxAgeMillis
    }
}
