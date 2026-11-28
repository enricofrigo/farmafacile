package eu.frigo.farmafacile.data.local.aifa

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AifaMedicineEntity::class,
        AifaMedicineStagingEntity::class,
        MedicalDeviceEntity::class,
        MedicalDeviceStagingEntity::class,
        CatalogMetadataEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class AifaCatalogDatabase : RoomDatabase() {
    abstract fun aifaMedicineDao(): AifaMedicineDao
    abstract fun medicalDeviceDao(): MedicalDeviceDao
    abstract fun catalogMetadataDao(): CatalogMetadataDao

    companion object {
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `aifa_medicines_staging` (
                        `aic` TEXT NOT NULL,
                        `denominazione` TEXT NOT NULL,
                        `descrizione` TEXT NOT NULL,
                        `principioAttivo` TEXT,
                        `ditta` TEXT,
                        `forma` TEXT,
                        `codiceAtc` TEXT,
                        `linkBugiardino` TEXT,
                        `linkRcp` TEXT,
                        `statoAmministrativo` TEXT,
                        `fornitura` TEXT,
                        PRIMARY KEY(`aic`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `medical_devices_staging` (
                        `rdmId` TEXT NOT NULL,
                        `denominazioneCommerciale` TEXT NOT NULL,
                        `fabbricante` TEXT,
                        `cod_catalogo_fabbr_ass` TEXT,
                        `classificazioneCnd` TEXT,
                        `descrizioneCnd` TEXT,
                        `tipologiaDm` TEXT,
                        `isIscrittoRepertorio` INTEGER NOT NULL,
                        PRIMARY KEY(`rdmId`)
                    )
                    """.trimIndent()
                )
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_2_3
        )
    }
}
