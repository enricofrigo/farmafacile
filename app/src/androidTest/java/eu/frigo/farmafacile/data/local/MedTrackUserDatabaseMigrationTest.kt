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
}
