package eu.frigo.farmafacile.data.repository

import eu.frigo.farmafacile.data.local.aifa.AifaMedicineDao
import eu.frigo.farmafacile.data.local.aifa.AifaMedicineStagingEntity
import eu.frigo.farmafacile.data.local.aifa.CatalogMetadataDao
import eu.frigo.farmafacile.data.local.aifa.CatalogMetadataEntity
import eu.frigo.farmafacile.data.remote.aifa.AifaCsvStreamingParser
import eu.frigo.farmafacile.data.remote.aifa.AifaRemoteDataSource
import eu.frigo.farmafacile.di.IoDispatcher
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.model.SyncProgress
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AifaCatalogRepositoryImpl @Inject constructor(
    private val aifaMedicineDao: AifaMedicineDao,
    private val catalogMetadataDao: CatalogMetadataDao,
    private val remoteDataSource: AifaRemoteDataSource,
    private val csvParser: AifaCsvStreamingParser,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : AifaCatalogRepository {

    companion object {
        const val METADATA_KEY_LAST_UPDATED = "last_updated"
        const val ESTIMATED_AIFA_TOTAL_RECORDS = 150_000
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

    override fun getCatalogTotalCount(): Flow<Int> {
        return aifaMedicineDao.count()
    }

    override suspend fun syncCatalog(onProgress: ((progress: SyncProgress) -> Unit)?): Result<Int> = withContext(ioDispatcher) {
        runCatching {
            var downloadedFile: File? = null
            var totalImported = 0

            try {
                // Step 1: Download stage with live byte progress
                downloadedFile = remoteDataSource.downloadAifaCsvFile { downloaded, total ->
                    onProgress?.invoke(SyncProgress.Downloading(downloaded, total))
                }

                // Step 2: Stream into staging table (live catalog remains untouched during import)
                val previousCount = aifaMedicineDao.countSync()
                aifaMedicineDao.clearStaging()

                BufferedInputStream(FileInputStream(downloadedFile), 65536).use { inputStream ->
                    totalImported = csvParser.parseStream(inputStream) { batch, runningTotal ->
                        aifaMedicineDao.insertStagingBatch(batch.map(AifaMedicineStagingEntity::fromLive))
                        onProgress?.invoke(
                            SyncProgress.Importing(
                                importedCount = runningTotal,
                                estimatedTotal = ESTIMATED_AIFA_TOTAL_RECORDS
                            )
                        )
                    }
                }

                // Step 3: Validate safety threshold (>= 80% of previous catalog) before atomic swap
                CatalogImportValidator.validateImportedCount(
                    catalogName = "AIFA",
                    importedCount = totalImported,
                    previousCount = previousCount
                )

                // Step 4: Atomically swap staging -> live and update metadata
                aifaMedicineDao.swapStagingToLive()
                catalogMetadataDao.setMetadata(
                    CatalogMetadataEntity(
                        key = METADATA_KEY_LAST_UPDATED,
                        timestamp = System.currentTimeMillis(),
                        count = totalImported
                    )
                )
            } catch (e: Exception) {
                runCatching { aifaMedicineDao.clearStaging() }
                throw e
            } finally {
                downloadedFile?.delete()
            }

            totalImported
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
