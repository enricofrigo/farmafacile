package eu.frigo.farmafacile.data.local.user

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

@Database(
    entities = [
        MedicineListEntity::class,
        UserMedicineEntity::class,
        DoseLogEntity::class,
        SyncLogEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class MedTrackUserDatabase : RoomDatabase() {
    abstract fun medicineListDao(): MedicineListDao
    abstract fun userMedicineDao(): UserMedicineDao
    abstract fun doseLogDao(): DoseLogDao
    abstract fun syncLogDao(): SyncLogDao

    companion object {
        val ALL_MIGRATIONS: Array<Migration> = emptyArray()
    }
}
