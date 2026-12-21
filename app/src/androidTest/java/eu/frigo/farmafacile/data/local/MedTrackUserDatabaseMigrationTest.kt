package eu.frigo.farmafacile.data.local

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class MedTrackUserDatabaseMigrationTest {

    companion object {
        private const val TEST_DB = "medtrack_user_migration_test.db"
    }

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MedTrackUserDatabase::class.java
    )

    @Test
    @Throws(IOException::class)
    fun createV1AndValidateLatestSchema() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                """
                INSERT INTO medicine_lists
                    (id, name, description, isShared, driveFileId, driveFolderName, createdAt, updatedAt)
                VALUES
                    ('list-uuid-1', 'Casa', 'Armadietto', 0, NULL, NULL, 1000, 1000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO user_medicines
                    (id, listId, name, activeIngredient, aic, expiryDate, lotNumber, serialNumber,
                     quantity, notes, leafletUrl, dosageScheduleJson, isManualEntry, isDeleted, createdAt, updatedAt)
                VALUES
                    ('med-uuid-1', 'list-uuid-1', 'Tachipirina 500', 'Paracetamolo', '000367045',
                     '2027-01-31', 'LOT01', 'SN01', 2, NULL, NULL, NULL, 0, 0, 1000, 1000)
                """.trimIndent()
            )
            close()
        }

        // Open with Room to validate that all registered migrations reach the current schema cleanly.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.databaseBuilder(context, MedTrackUserDatabase::class.java, TEST_DB)
            .addMigrations(*MedTrackUserDatabase.ALL_MIGRATIONS)
            .build()
        try {
            val cursor = db.openHelper.writableDatabase.query(
                "SELECT id, name, quantity, isDeleted FROM user_medicines WHERE id = 'med-uuid-1'"
            )
            cursor.use {
                assertTrue(it.moveToFirst())
                assertEquals("med-uuid-1", it.getString(0))
                assertEquals("Tachipirina 500", it.getString(1))
                assertEquals(2, it.getInt(2))
                assertEquals(0, it.getInt(3))
            }
        } finally {
            db.close()
        }
    }

    @Test
    @Throws(IOException::class)
    fun migrate1To2NormalizesAndDeduplicatesDoseLogs() {
        val migrationDbName = "medtrack_user_migration_1_2_test.db"
        helper.createDatabase(migrationDbName, 1).apply {
            // Insert two logs for the same (medicineId, slot) using the two legacy formats
            execSQL(
                """
                INSERT INTO dose_logs
                    (id, medicineId, medicineName, scheduledTime, actionTime, status, createdAt)
                VALUES
                    ('log-1', 'med-1', 'Tachipirina', '2026-11-27 08:00', 1000, 'SKIPPED', 1000),
                    ('log-2', 'med-1', 'Tachipirina', '2026-11-27T08:00:00', 2000, 'TAKEN', 2000),
                    ('log-3', 'med-1', 'Tachipirina', '2026-11-27 20:00', 3000, 'TAKEN', 3000)
                """.trimIndent()
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            migrationDbName,
            2,
            true,
            MedTrackUserDatabase.MIGRATION_1_2
        )
        migratedDb.use { db ->
            val cursor = db.query(
                "SELECT id, scheduledTime, status FROM dose_logs ORDER BY scheduledTime ASC"
            )
            cursor.use {
                assertEquals(2, it.count)
                assertTrue(it.moveToFirst())
                assertEquals("log-2", it.getString(0))
                assertEquals("2026-11-27T08:00", it.getString(1))
                assertEquals("TAKEN", it.getString(2))

                assertTrue(it.moveToNext())
                assertEquals("log-3", it.getString(0))
                assertEquals("2026-11-27T20:00", it.getString(1))
                assertEquals("TAKEN", it.getString(2))
            }
        }
    }

    @Test
    @Throws(IOException::class)
    fun migrate2To3AddsPaoColumnsAndSerialNumberIndex() {
        val migrationDbName = "medtrack_user_migration_2_3_test.db"
        helper.createDatabase(migrationDbName, 2).apply {
            execSQL(
                """
                INSERT INTO medicine_lists
                    (id, name, description, isShared, driveFileId, driveFolderName, createdAt, updatedAt)
                VALUES
                    ('list-1', 'Casa', NULL, 0, NULL, NULL, 1000, 1000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO user_medicines
                    (id, listId, name, activeIngredient, aic, expiryDate, lotNumber, serialNumber,
                     quantity, notes, leafletUrl, dosageScheduleJson, isManualEntry, isDeleted, createdAt, updatedAt)
                VALUES
                    ('med-1', 'list-1', 'Collirio Test', 'Ipromellosa', '012745028',
                     '2028-06-30', 'LOT1', 'SN-001', 1, NULL, NULL, NULL, 0, 0, 1000, 1000)
                """.trimIndent()
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            migrationDbName,
            3,
            true,
            MedTrackUserDatabase.MIGRATION_2_3
        )
        migratedDb.use { db ->
            val cursor = db.query(
                "SELECT id, openedDate, paoDays, serialNumber FROM user_medicines WHERE serialNumber = 'SN-001'"
            )
            cursor.use {
                assertTrue(it.moveToFirst())
                assertEquals("med-1", it.getString(0))
                assertTrue(it.isNull(1))
                assertTrue(it.isNull(2))
                assertEquals("SN-001", it.getString(3))
            }
        }
    }

    @Test
    @Throws(IOException::class)
    fun migrate3To4AddsLocalLeafletPdfPathColumn() {
        val migrationDbName = "medtrack_user_migration_3_4_test.db"
        helper.createDatabase(migrationDbName, 3).apply {
            execSQL(
                """
                INSERT INTO medicine_lists
                    (id, name, description, isShared, driveFileId, driveFolderName, createdAt, updatedAt)
                VALUES
                    ('list-1', 'Casa', NULL, 0, NULL, NULL, 1000, 1000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO user_medicines
                    (id, listId, name, activeIngredient, aic, expiryDate, openedDate, paoDays, lotNumber, serialNumber,
                     quantity, notes, leafletUrl, dosageScheduleJson, isManualEntry, isDeleted, createdAt, updatedAt)
                VALUES
                    ('med-1', 'list-1', 'Amoxicillina', 'Amoxicillina', '025669021',
                     '2028-06-30', NULL, NULL, 'LOT1', 'SN-001', 12, NULL, NULL, NULL, 0, 0, 1000, 1000)
                """.trimIndent()
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            migrationDbName,
            4,
            true,
            MedTrackUserDatabase.MIGRATION_3_4
        )
        migratedDb.use { db ->
            val cursor = db.query("SELECT id, localLeafletPdfPath FROM user_medicines WHERE id = 'med-1'")
            cursor.use {
                assertTrue(it.moveToFirst())
                assertEquals("med-1", it.getString(0))
                assertTrue(it.isNull(1))
            }
        }
    }
}
