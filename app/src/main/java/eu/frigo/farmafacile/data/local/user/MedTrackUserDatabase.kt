package eu.frigo.farmafacile.data.local.user

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        MedicineListEntity::class,
        UserMedicineEntity::class,
        DoseLogEntity::class,
        SyncLogEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class MedTrackUserDatabase : RoomDatabase() {
    abstract fun medicineListDao(): MedicineListDao
    abstract fun userMedicineDao(): UserMedicineDao
    abstract fun doseLogDao(): DoseLogDao
    abstract fun syncLogDao(): SyncLogDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Normalize legacy space-separated or seconds-inclusive scheduledTime values to yyyy-MM-dd'T'HH:mm
                db.execSQL(
                    """
                    UPDATE dose_logs
                    SET scheduledTime = CASE
                        WHEN LENGTH(REPLACE(TRIM(scheduledTime), ' ', 'T')) >= 16
                            THEN SUBSTR(REPLACE(TRIM(scheduledTime), ' ', 'T'), 1, 16)
                        ELSE REPLACE(TRIM(scheduledTime), ' ', 'T')
                    END
                    """.trimIndent()
                )
                // 2. Deduplicate (medicineId, scheduledTime), keeping the most recent row
                db.execSQL(
                    """
                    DELETE FROM dose_logs
                    WHERE rowid NOT IN (
                        SELECT MAX(rowid)
                        FROM dose_logs
                        GROUP BY medicineId, scheduledTime
                    )
                    """.trimIndent()
                )
                // 3. Create unique index on (medicineId, scheduledTime)
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS `index_dose_logs_medicineId_scheduledTime`
                    ON `dose_logs` (`medicineId`, `scheduledTime`)
                    """.trimIndent()
                )
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2
        )
    }
}
