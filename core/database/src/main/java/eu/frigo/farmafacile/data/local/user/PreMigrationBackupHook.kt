package eu.frigo.farmafacile.data.local.user

/**
 * Hook invoked by [eu.frigo.farmafacile.di.DatabaseModule] right before opening
 * [MedTrackUserDatabase], allowing the app (or a dedicated backup/share module) to
 * capture a pre-migration safety snapshot without coupling `:core:database` to backup
 * serialization formats.
 */
fun interface PreMigrationBackupHook {
    fun snapshotIfUpgradeNeeded(dbName: String, targetVersion: Int)
}
