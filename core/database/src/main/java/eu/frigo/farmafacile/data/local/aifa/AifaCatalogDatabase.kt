package eu.frigo.farmafacile.data.local.aifa

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * Separate Room database storing ONLY public, re-downloadable catalog caches (AIFA & RDM).
 * Completely isolated from [eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase].
 */
@Database(
    entities = [
        AifaDrugEntity::class,
        AifaPackageEntity::class,
        RdmManufacturerEntity::class,
        RdmCndEntity::class,
        MedicalDeviceEntity::class,
        CatalogMetadataEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class AifaCatalogDatabase : RoomDatabase() {
    abstract fun aifaMedicineDao(): AifaMedicineDao
    abstract fun medicalDeviceDao(): MedicalDeviceDao
    abstract fun catalogMetadataDao(): CatalogMetadataDao

    companion object {
        const val DB_NAME = "aifa_catalog.db"
        const val AIFA_SNAPSHOT_SCHEMA_VERSION = 1
        const val RDM_SNAPSHOT_SCHEMA_VERSION = 1
    }
}
