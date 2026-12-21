package eu.frigo.farmafacile.data.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase
import java.io.File
import java.time.Instant

/**
 * Creates a lightweight JSON safety snapshot in `filesDir/backups/` before a Room schema upgrade
 * executes on `medtrack_user.db`. Keeps at most [MAX_BACKUPS] rotated files.
 */
object PreMigrationBackupHelper {

    const val BACKUPS_DIR_NAME = "backups"
    const val MAX_BACKUPS = 2

    fun snapshotIfUpgradeNeeded(
        context: Context,
        dbName: String = "medtrack_user.db",
        targetVersion: Int = MedTrackUserDatabase.DB_VERSION
    ): File? {
        val dbFile = context.getDatabasePath(dbName)
        if (!dbFile.exists() || dbFile.length() == 0L) return null

        val currentVersion = readSqliteVersion(dbFile) ?: return null
        if (currentVersion >= targetVersion) return null

        return createSnapshotFromDatabaseFile(
            backupsDir = File(context.filesDir, BACKUPS_DIR_NAME),
            dbFile = dbFile,
            currentVersion = currentVersion,
            targetVersion = targetVersion
        )
    }

    internal fun createSnapshotFromDatabaseFile(
        backupsDir: File,
        dbFile: File,
        currentVersion: Int,
        targetVersion: Int
    ): File? {
        if (!backupsDir.exists()) backupsDir.mkdirs()

        val payload = runCatching {
            SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                BackupPayload(
                    schemaVersion = BackupPayload.CURRENT_SCHEMA_VERSION,
                    dbVersion = currentVersion,
                    exportedAtEpochMillis = Instant.now().toEpochMilli(),
                    lists = readLists(db),
                    medicines = readMedicines(db),
                    doseLogs = readDoseLogs(db)
                )
            }
        }.getOrNull() ?: return null

        val fileName = BackupSerializer.sanitizeBackupFileName(
            "pre_migration_v${currentVersion}_to_v${targetVersion}_${System.currentTimeMillis()}.json"
        )
        val outFile = File(backupsDir, fileName)
        outFile.writeText(BackupSerializer.encode(payload), Charsets.UTF_8)
        rotateBackups(backupsDir, MAX_BACKUPS)
        return outFile
    }

    internal fun rotateBackups(backupsDir: File, maxBackups: Int = MAX_BACKUPS) {
        val files = backupsDir.listFiles { file -> file.isFile && file.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            ?: return
        if (files.size <= maxBackups) return
        files.drop(maxBackups).forEach { oldFile ->
            runCatching { oldFile.delete() }
        }
    }

    private fun readSqliteVersion(dbFile: File): Int? = runCatching {
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
    }.getOrNull()

    private fun readLists(db: SQLiteDatabase): List<BackupMedicineList> {
        val result = mutableListOf<BackupMedicineList>()
        runCatching {
            db.rawQuery("SELECT * FROM medicine_lists", null).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(
                        BackupMedicineList(
                            id = cursor.getStringOrDefault("id"),
                            name = cursor.getStringOrDefault("name"),
                            description = cursor.getNullableString("description"),
                            isShared = cursor.getIntOrDefault("isShared") != 0,
                            createdAt = cursor.getLongOrDefault("createdAt"),
                            updatedAt = cursor.getLongOrDefault("updatedAt")
                        )
                    )
                }
            }
        }
        return result
    }

    private fun readMedicines(db: SQLiteDatabase): List<BackupUserMedicine> {
        val result = mutableListOf<BackupUserMedicine>()
        runCatching {
            db.rawQuery("SELECT * FROM user_medicines", null).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(
                        BackupUserMedicine(
                            id = cursor.getStringOrDefault("id"),
                            listId = cursor.getStringOrDefault("listId"),
                            name = cursor.getStringOrDefault("name"),
                            activeIngredient = cursor.getNullableString("activeIngredient"),
                            aic = cursor.getNullableString("aic"),
                            expiryDate = cursor.getNullableString("expiryDate"),
                            openedDate = cursor.getNullableString("openedDate"),
                            paoDays = cursor.getNullableInt("paoDays"),
                            lotNumber = cursor.getNullableString("lotNumber"),
                            serialNumber = cursor.getNullableString("serialNumber"),
                            quantity = cursor.getIntOrDefault("quantity", 1),
                            notes = cursor.getNullableString("notes"),
                            leafletUrl = cursor.getNullableString("leafletUrl"),
                            localLeafletPdfPath = cursor.getNullableString("localLeafletPdfPath"),
                            dosageScheduleJson = cursor.getNullableString("dosageScheduleJson"),
                            isManualEntry = cursor.getIntOrDefault("isManualEntry") != 0,
                            isDeleted = cursor.getIntOrDefault("isDeleted") != 0,
                            createdAt = cursor.getLongOrDefault("createdAt"),
                            updatedAt = cursor.getLongOrDefault("updatedAt")
                        )
                    )
                }
            }
        }
        return result
    }

    private fun readDoseLogs(db: SQLiteDatabase): List<BackupDoseLog> {
        val result = mutableListOf<BackupDoseLog>()
        runCatching {
            db.rawQuery("SELECT * FROM dose_logs", null).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(
                        BackupDoseLog(
                            id = cursor.getStringOrDefault("id"),
                            medicineId = cursor.getStringOrDefault("medicineId"),
                            medicineName = cursor.getStringOrDefault("medicineName"),
                            scheduledTime = cursor.getStringOrDefault("scheduledTime"),
                            actionTime = cursor.getNullableLong("actionTime"),
                            status = cursor.getStringOrDefault("status", "PENDING"),
                            createdAt = cursor.getLongOrDefault("createdAt")
                        )
                    )
                }
            }
        }
        return result
    }

    private fun android.database.Cursor.getStringOrDefault(column: String, default: String = ""): String {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getString(idx) else default
    }

    private fun android.database.Cursor.getNullableString(column: String): String? {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getString(idx) else null
    }

    private fun android.database.Cursor.getIntOrDefault(column: String, default: Int = 0): Int {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getInt(idx) else default
    }

    private fun android.database.Cursor.getNullableInt(column: String): Int? {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getInt(idx) else null
    }

    private fun android.database.Cursor.getLongOrDefault(column: String, default: Long = 0L): Long {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getLong(idx) else default
    }

    private fun android.database.Cursor.getNullableLong(column: String): Long? {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getLong(idx) else null
    }
}
