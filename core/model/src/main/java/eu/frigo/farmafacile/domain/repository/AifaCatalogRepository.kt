package eu.frigo.farmafacile.domain.repository

import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.model.SyncProgress
import kotlinx.coroutines.flow.Flow

interface AifaCatalogRepository {
    suspend fun getMedicineByAic(aic: String): AifaMedicine?
    suspend fun searchMedicines(query: String, limit: Int = 50): List<AifaMedicine>
    fun getCatalogLastUpdatedTimestamp(): Flow<Long?>
    fun getCatalogVersion(): Flow<String?>
    fun getCatalogTotalCount(): Flow<Int>
    suspend fun syncCatalog(onProgress: ((progress: SyncProgress) -> Unit)? = null): Result<Int>
    suspend fun isCatalogOutdated(maxAgeDays: Long = 100): Boolean
}
