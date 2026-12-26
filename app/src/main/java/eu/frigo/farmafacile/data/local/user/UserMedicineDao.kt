package eu.frigo.farmafacile.data.local.user

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface UserMedicineDao {

    @Query("SELECT * FROM user_medicines WHERE listId = :listId AND isDeleted = 0 ORDER BY expiryDate IS NULL ASC, expiryDate ASC")
    fun getActiveMedicinesByList(listId: String): Flow<List<UserMedicineEntity>>

    @Query("SELECT * FROM user_medicines WHERE listId = :listId")
    suspend fun getAllMedicinesByListSync(listId: String): List<UserMedicineEntity>

    @Query("SELECT * FROM user_medicines WHERE isDeleted = 0")
    fun getAllActiveMedicines(): Flow<List<UserMedicineEntity>>

    @Query("SELECT * FROM user_medicines WHERE isDeleted = 0")
    suspend fun getAllActiveMedicinesSync(): List<UserMedicineEntity>

    @Query("SELECT * FROM user_medicines ORDER BY createdAt ASC")
    suspend fun getAllMedicinesSync(): List<UserMedicineEntity>

    @Query("SELECT * FROM user_medicines WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): UserMedicineEntity?

    @Query("SELECT * FROM user_medicines WHERE listId = :listId AND serialNumber = :serialNumber AND isDeleted = 0 LIMIT 1")
    suspend fun findActiveBySerialNumber(listId: String, serialNumber: String): UserMedicineEntity?

    @Query("SELECT * FROM user_medicines WHERE aic = :aic AND isDeleted = 0 ORDER BY updatedAt DESC LIMIT 1")
    suspend fun findLatestByAic(aic: String): UserMedicineEntity?

    @Upsert
    suspend fun insertOrUpdate(medicine: UserMedicineEntity)

    @Transaction
    suspend fun splitAndOpen(originalClosed: UserMedicineEntity, openedBox: UserMedicineEntity) {
        insertOrUpdate(originalClosed)
        insertOrUpdate(openedBox)
    }

    @Upsert
    suspend fun insertOrUpdateBatch(medicines: List<UserMedicineEntity>)

    @Query("UPDATE user_medicines SET isDeleted = 1, updatedAt = :timestamp WHERE id = :id")
    suspend fun softDelete(id: String, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE user_medicines SET isDeleted = 0, updatedAt = :timestamp WHERE id = :id")
    suspend fun restore(id: String, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM user_medicines")
    suspend fun clearAll()
}
