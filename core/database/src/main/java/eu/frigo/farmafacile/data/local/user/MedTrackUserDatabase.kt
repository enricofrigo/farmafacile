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
    version = MedTrackUserDatabase.DB_VERSION,
    exportSchema = true
)
abstract class MedTrackUserDatabase : RoomDatabase() {
    abstract fun medicineListDao(): MedicineListDao
    abstract fun userMedicineDao(): UserMedicineDao
    abstract fun doseLogDao(): DoseLogDao
    abstract fun syncLogDao(): SyncLogDao

    companion object {
        const val DB_NAME = "medtrack_user.db"
        const val DB_VERSION = 4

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

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `user_medicines` ADD COLUMN `openedDate` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `user_medicines` ADD COLUMN `paoDays` INTEGER DEFAULT NULL")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_user_medicines_serialNumber` ON `user_medicines` (`serialNumber`)"
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `user_medicines` ADD COLUMN `localLeafletPdfPath` TEXT DEFAULT NULL")
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4
        )
    }
}
