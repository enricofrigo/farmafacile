package eu.frigo.farmafacile.data.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PreMigrationBackupHelperTest {

    @Test
    fun `creates valid JSON snapshot and rotates keeping at most 2 backup files`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempDir = File(context.cacheDir, "pre_migration_test_${System.currentTimeMillis()}").apply { mkdirs() }
        val backupsDir = File(tempDir, "backups").apply { mkdirs() }
        val dbFile = File(tempDir, "medtrack_user.db")

        try {
            SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
                db.version = 3
                db.execSQL("CREATE TABLE medicine_lists (id TEXT PRIMARY KEY, name TEXT, description TEXT, isShared INTEGER, createdAt INTEGER, updatedAt INTEGER)")
                db.execSQL("CREATE TABLE user_medicines (id TEXT PRIMARY KEY, listId TEXT, name TEXT, quantity INTEGER, isManualEntry INTEGER, isDeleted INTEGER, createdAt INTEGER, updatedAt INTEGER)")
                db.execSQL("CREATE TABLE dose_logs (id TEXT PRIMARY KEY, medicineId TEXT, medicineName TEXT, scheduledTime TEXT, actionTime INTEGER, status TEXT, createdAt INTEGER)")
                db.execSQL("INSERT INTO medicine_lists VALUES ('l1', 'Casa', NULL, 0, 1, 1)")
                db.execSQL("INSERT INTO user_medicines VALUES ('m1', 'l1', 'Lasonil', 1, 0, 0, 1, 1)")
            }

            // Create 3 snapshots to verify rotation caps at 2 files
            val first = PreMigrationBackupHelper.createSnapshotFromDatabaseFile(backupsDir, dbFile, 3, 4)
            Thread.sleep(10)
            val second = PreMigrationBackupHelper.createSnapshotFromDatabaseFile(backupsDir, dbFile, 3, 4)
            Thread.sleep(10)
            val third = PreMigrationBackupHelper.createSnapshotFromDatabaseFile(backupsDir, dbFile, 3, 4)

            assertNotNull(first)
            assertNotNull(second)
            assertNotNull(third)

            val remaining = backupsDir.listFiles { f -> f.name.endsWith(".json") }!!.toList()
            assertEquals(PreMigrationBackupHelper.MAX_BACKUPS, remaining.size)

            val parsed = BackupSerializer.decodeAndValidate(third!!.readText(Charsets.UTF_8)).getOrThrow()
            assertEquals("Casa", parsed.lists.first().name)
            assertEquals("Lasonil", parsed.medicines.first().name)
            assertTrue(third.name.startsWith("pre_migration_v3_to_v4_"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
