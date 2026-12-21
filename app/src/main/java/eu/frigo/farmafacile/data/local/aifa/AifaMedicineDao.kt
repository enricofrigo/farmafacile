package eu.frigo.farmafacile.data.local.aifa

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface AifaMedicineDao {

    @Query("SELECT * FROM aifa_medicines WHERE aic = :aic LIMIT 1")
    suspend fun getByAic(aic: String): AifaMedicineEntity?

    @Query("SELECT * FROM aifa_medicines WHERE aic LIKE :aic6 || '%' ORDER BY aic ASC LIMIT 1")
    suspend fun getByAic6Prefix(aic6: String): AifaMedicineEntity?

    @Query("""
        SELECT * FROM aifa_medicines 
        WHERE denominazione LIKE '%' || :query || '%' 
           OR principioAttivo LIKE '%' || :query || '%' 
           OR aic LIKE '%' || :query || '%' 
        LIMIT :limit
    """)
    suspend fun searchMedicines(query: String, limit: Int = 50): List<AifaMedicineEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBatch(medicines: List<AifaMedicineEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStagingBatch(medicines: List<AifaMedicineStagingEntity>)

    @Query("DELETE FROM aifa_medicines_staging")
    suspend fun clearStaging()

    @Query(
        """
        INSERT OR REPLACE INTO aifa_medicines
            (aic, denominazione, descrizione, principioAttivo, ditta, forma, codiceAtc, linkBugiardino, linkRcp, statoAmministrativo, fornitura)
        SELECT
            aic, denominazione, descrizione, principioAttivo, ditta, forma, codiceAtc, linkBugiardino, linkRcp, statoAmministrativo, fornitura
        FROM aifa_medicines_staging
        """
    )
    suspend fun copyStagingToLive()

    @Transaction
    suspend fun swapStagingToLive() {
        clearCatalog()
        copyStagingToLive()
        clearStaging()
    }

    @Query("DELETE FROM aifa_medicines")
    suspend fun clearCatalog()

    @Query("SELECT COUNT(*) FROM aifa_medicines")
    fun count(): Flow<Int>

    @Query("SELECT COUNT(*) FROM aifa_medicines")
    suspend fun countSync(): Int
}
