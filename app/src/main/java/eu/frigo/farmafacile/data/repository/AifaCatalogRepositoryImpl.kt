package eu.frigo.farmafacile.data.repository

import eu.frigo.farmafacile.data.local.aifa.AifaCatalogDatabase
import eu.frigo.farmafacile.data.local.aifa.AifaMedicineDao
import eu.frigo.farmafacile.data.local.aifa.CatalogMetadataDao
import eu.frigo.farmafacile.data.local.aifa.CatalogMetadataEntity
import eu.frigo.farmafacile.data.local.aifa.SqliteSnapshotImporter
import eu.frigo.farmafacile.data.remote.catalog.CatalogSnapshotRemoteDataSource
import eu.frigo.farmafacile.di.IoDispatcher
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.model.SyncProgress
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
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
class AifaCatalogRepositoryImpl @Inject constructor(
    private val aifaMedicineDao: AifaMedicineDao,
    private val catalogMetadataDao: CatalogMetadataDao,
    private val remoteDataSource: CatalogSnapshotRemoteDataSource,
    private val snapshotImporter: SqliteSnapshotImporter,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : AifaCatalogRepository {

    companion object {
        const val METADATA_KEY_LAST_UPDATED = "last_updated"
        const val DEFAULT_OUTDATED_DAYS = 100L
    }

    override suspend fun getMedicineByAic(aic: String): AifaMedicine? = withContext(ioDispatcher) {
        val cleanAic = aic.trim().padStart(9, '0')
        val exact = aifaMedicineDao.getByAic(cleanAic)?.toDomain()
        if (exact != null) return@withContext exact
        // Fallback to 6-digit COD_FARMACO prefix for Italian medicines (0XXXXXXXX)
        if (cleanAic.length == 9 && cleanAic.startsWith("0")) {
            return@withContext aifaMedicineDao.getByAic6Prefix(cleanAic.take(6))?.toDomain()
        }
        null
    }

    override suspend fun searchMedicines(query: String, limit: Int): List<AifaMedicine> = withContext(ioDispatcher) {
        aifaMedicineDao.searchMedicines(query, limit).map { it.toDomain() }
    }

    override fun getCatalogLastUpdatedTimestamp(): Flow<Long?> {
        return catalogMetadataDao.getMetadata(METADATA_KEY_LAST_UPDATED).map { it?.timestamp }
    }

    override fun getCatalogVersion(): Flow<String?> {
        return catalogMetadataDao.getMetadata(METADATA_KEY_LAST_UPDATED).map { it?.version }
    }

    override fun getCatalogTotalCount(): Flow<Int> {
        return aifaMedicineDao.count()
    }

    override suspend fun syncCatalog(onProgress: ((progress: SyncProgress) -> Unit)?): Result<Int> = withContext(ioDispatcher) {
        runCatching {
            onProgress?.invoke(SyncProgress.Verifying())
            val manifest = remoteDataSource.fetchManifest()
            val artifact = manifest.aifa
                ?: throw IOException("Il manifest non contiene lo snapshot del catalogo AIFA")

            if (artifact.schemaVersion != AifaCatalogDatabase.AIFA_SNAPSHOT_SCHEMA_VERSION) {
                throw IOException(
                    "Schema catalogo AIFA v${artifact.schemaVersion} non supportato " +
                        "(atteso v${AifaCatalogDatabase.AIFA_SNAPSHOT_SCHEMA_VERSION}). Aggiorna l'app."
                )
            }

            val previousCount = aifaMedicineDao.countSync()
            val currentMeta = catalogMetadataDao.getMetadataSync(METADATA_KEY_LAST_UPDATED)
            if (previousCount > 0 && currentMeta?.sha256.equals(artifact.sha256, ignoreCase = true)) {
                catalogMetadataDao.setMetadata(
                    CatalogMetadataEntity(
                        key = METADATA_KEY_LAST_UPDATED,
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
                    catalogKey = "aifa"
                ) { downloaded, total ->
                    val effectiveTotal = if (total > 0L) total else artifact.compressedBytes
                    onProgress?.invoke(SyncProgress.Downloading(downloaded, effectiveTotal))
                }

                onProgress?.invoke(SyncProgress.Verifying(artifact.recordCount.takeIf { it > 0 }))
                val importedCount = snapshotImporter.importAifaSnapshot(
                    gzipFile = downloadedArchive,
                    artifact = artifact,
                    metadataKey = METADATA_KEY_LAST_UPDATED,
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

    override suspend fun isCatalogOutdated(maxAgeDays: Long): Boolean = withContext(ioDispatcher) {
        val metadata = catalogMetadataDao.getMetadataSync(METADATA_KEY_LAST_UPDATED)
        if (metadata == null) return@withContext true
        val ageMillis = System.currentTimeMillis() - metadata.timestamp
        val maxAgeMillis = TimeUnit.DAYS.toMillis(maxAgeDays)
        ageMillis > maxAgeMillis
    }
}
