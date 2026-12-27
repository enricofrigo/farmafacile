package eu.frigo.farmafacile.data.local.user

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface MedicineListDao {

    @Query("SELECT * FROM medicine_lists ORDER BY createdAt ASC")
    fun getAllLists(): Flow<List<MedicineListEntity>>

    @Query("SELECT * FROM medicine_lists ORDER BY createdAt ASC")
    suspend fun getAllListsSync(): List<MedicineListEntity>

    @Query("SELECT * FROM medicine_lists WHERE id = :id LIMIT 1")
    suspend fun getListById(id: String): MedicineListEntity?

    @Upsert
    suspend fun insertOrUpdate(list: MedicineListEntity)

    @Upsert
    suspend fun insertOrUpdateBatch(lists: List<MedicineListEntity>)

    @Query("DELETE FROM medicine_lists WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM medicine_lists")
    suspend fun clearAll()
}
