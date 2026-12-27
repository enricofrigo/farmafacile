package eu.frigo.farmafacile.data.local.aifa

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteStatement
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.frigo.farmafacile.data.remote.catalog.CatalogArtifactDto
import eu.frigo.farmafacile.data.repository.CatalogImportValidator
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Decompresses, validates, and atomically imports pre-processed `.sqlite.gz` catalog snapshots
 * into [AifaCatalogDatabase] using Room's native [withTransaction] and prepared statements.
 *
 * Why a separate read-only [SQLiteDatabase] + Room [withTransaction] (instead of `ATTACH DATABASE`):
 * - `ATTACH`/`DETACH` on Room's managed connection can break Room's `TEMP` table
 *   `room_table_modification_log` on Android SQLite WAL pools.
 * - Streaming directly from an isolated read-only snapshot handle into compiled
 *   [SupportSQLiteStatement]s inside [withTransaction] keeps Room's invalidation tracker
 *   100% consistent, avoids allocating Kotlin entity objects per row, and emits live progress.
 * - [eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase] is never touched.
 */
@Singleton
class SqliteSnapshotImporter internal constructor(
    private val cacheDir: File,
    private val database: AifaCatalogDatabase
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        database: AifaCatalogDatabase
    ) : this(
        cacheDir = context.cacheDir,
        database = database
    )

    private val importMutex = Mutex()

    companion object {
        private const val BUFFER_SIZE = 65536
        private const val DECOMPRESSION_HEADROOM_BYTES = 32L * 1024L * 1024L // 32 MB margin
        private const val HARD_MAX_UNCOMPRESSED_BYTES = 700L * 1024L * 1024L // 700 MB safety cap
        private const val AIFA_PROGRESS_STEP = 5_000
        private const val RDM_PROGRESS_STEP = 25_000
    }

    suspend fun importAifaSnapshot(
        gzipFile: File,
        artifact: CatalogArtifactDto,
        metadataKey: String,
        previousCount: Int,
        onImportProgress: ((importedCount: Int, totalCount: Int) -> Unit)? = null
    ): Int = importMutex.withLock {
        val incomingFile = File(cacheDir, "incoming_aifa_snapshot.sqlite")
        try {
            decompressGzipWithLimit(gzipFile, incomingFile, artifact.uncompressedBytes)
            openValidatedSnapshot(
                incomingFile = incomingFile,
                expectedCatalogType = "aifa",
                expectedSchemaVersion = AifaCatalogDatabase.AIFA_SNAPSHOT_SCHEMA_VERSION,
                countTable = "aifa_packages",
                catalogDisplayName = "AIFA",
                previousCount = previousCount
            ).use { (incomingDb, incomingCount) ->
                database.withTransaction {
                    val liveDb = database.openHelper.writableDatabase
                    liveDb.execSQL("DELETE FROM aifa_packages")
                    liveDb.execSQL("DELETE FROM aifa_drugs")

                    val insertDrugStmt = liveDb.compileStatement(
                        """
                        INSERT INTO aifa_drugs
                            (codFarmaco, denominazione, principioAttivo, ditta, codiceAtc, linkBugiardino, linkRcp)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """.trimIndent()
                    )
                    insertDrugStmt.use { stmt ->
                        incomingDb.rawQuery(
                            """
                            SELECT codFarmaco, denominazione, principioAttivo, ditta, codiceAtc, linkBugiardino, linkRcp
                            FROM aifa_drugs
                            """.trimIndent(),
                            null
                        ).use { cursor ->
                            while (cursor.moveToNext()) {
                                coroutineContext.ensureActive()
                                stmt.clearBindings()
                                stmt.bindString(1, cursor.getString(0))
                                stmt.bindString(2, cursor.getString(1))
                                stmt.bindNullableString(3, cursor, 2)
                                stmt.bindNullableString(4, cursor, 3)
                                stmt.bindNullableString(5, cursor, 4)
                                stmt.bindNullableString(6, cursor, 5)
                                stmt.bindNullableString(7, cursor, 6)
                                stmt.executeInsert()
                            }
                        }
                    }

                    var importedPackages = 0
                    val insertPackageStmt = liveDb.compileStatement(
                        """
                        INSERT INTO aifa_packages
                            (aic, codFarmaco, descrizione, forma, statoAmministrativo, fornitura)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """.trimIndent()
                    )
                    insertPackageStmt.use { stmt ->
                        incomingDb.rawQuery(
                            """
                            SELECT aic, codFarmaco, descrizione, forma, statoAmministrativo, fornitura
                            FROM aifa_packages
                            """.trimIndent(),
                            null
                        ).use { cursor ->
                            while (cursor.moveToNext()) {
                                if (importedPackages % AIFA_PROGRESS_STEP == 0) {
                                    coroutineContext.ensureActive()
                                }
                                stmt.clearBindings()
                                stmt.bindString(1, cursor.getString(0))
                                stmt.bindString(2, cursor.getString(1))
                                stmt.bindString(3, cursor.getString(2))
                                stmt.bindNullableString(4, cursor, 3)
                                stmt.bindNullableString(5, cursor, 4)
                                stmt.bindNullableString(6, cursor, 5)
                                stmt.executeInsert()
                                importedPackages++
                                if (importedPackages % AIFA_PROGRESS_STEP == 0) {
                                    onImportProgress?.invoke(importedPackages, incomingCount)
                                }
                            }
                        }
                    }

                    database.catalogMetadataDao().setMetadata(
                        CatalogMetadataEntity(
                            key = metadataKey,
                            timestamp = System.currentTimeMillis(),
                            count = incomingCount,
                            version = artifact.version.takeIf { it.isNotBlank() },
                            sha256 = artifact.sha256.lowercase()
                        )
                    )
                }

                onImportProgress?.invoke(incomingCount, incomingCount)
                incomingCount
            }
        } finally {
            incomingFile.delete()
        }
    }

    suspend fun importRdmSnapshot(
        gzipFile: File,
        artifact: CatalogArtifactDto,
        metadataKey: String,
        previousCount: Int,
        onImportProgress: ((importedCount: Int, totalCount: Int) -> Unit)? = null
    ): Int = importMutex.withLock {
        val incomingFile = File(cacheDir, "incoming_rdm_snapshot.sqlite")
        try {
            decompressGzipWithLimit(gzipFile, incomingFile, artifact.uncompressedBytes)
            openValidatedSnapshot(
                incomingFile = incomingFile,
                expectedCatalogType = "rdm",
                expectedSchemaVersion = AifaCatalogDatabase.RDM_SNAPSHOT_SCHEMA_VERSION,
                countTable = "medical_devices",
                catalogDisplayName = "Dispositivi Medici",
                previousCount = previousCount
            ).use { (incomingDb, incomingCount) ->
                database.withTransaction {
                    val liveDb = database.openHelper.writableDatabase
                    liveDb.execSQL("DELETE FROM medical_devices")
                    liveDb.execSQL("DELETE FROM rdm_manufacturers")
                    liveDb.execSQL("DELETE FROM rdm_cnd")

                    val insertMfgStmt = liveDb.compileStatement(
                        "INSERT INTO rdm_manufacturers (id, name) VALUES (?, ?)"
                    )
                    insertMfgStmt.use { stmt ->
                        incomingDb.rawQuery("SELECT id, name FROM rdm_manufacturers", null).use { cursor ->
                            while (cursor.moveToNext()) {
                                coroutineContext.ensureActive()
                                stmt.clearBindings()
                                stmt.bindLong(1, cursor.getLong(0))
                                stmt.bindString(2, cursor.getString(1))
                                stmt.executeInsert()
                            }
                        }
                    }

                    val insertCndStmt = liveDb.compileStatement(
                        "INSERT INTO rdm_cnd (classificazioneCnd, descrizioneCnd) VALUES (?, ?)"
                    )
                    insertCndStmt.use { stmt ->
                        incomingDb.rawQuery(
                            "SELECT classificazioneCnd, descrizioneCnd FROM rdm_cnd",
                            null
                        ).use { cursor ->
                            while (cursor.moveToNext()) {
                                coroutineContext.ensureActive()
                                stmt.clearBindings()
                                stmt.bindString(1, cursor.getString(0))
                                stmt.bindNullableString(2, cursor, 1)
                                stmt.executeInsert()
                            }
                        }
                    }

                    var importedDevices = 0
                    val insertDeviceStmt = liveDb.compileStatement(
                        """
                        INSERT INTO medical_devices
                            (rdmId, denominazioneCommerciale, manufacturerId, cod_catalogo_fabbr_ass,
                             classificazioneCnd, tipologiaDm, isIscrittoRepertorio)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """.trimIndent()
                    )
                    insertDeviceStmt.use { stmt ->
                        incomingDb.rawQuery(
                            """
                            SELECT rdmId, denominazioneCommerciale, manufacturerId, cod_catalogo_fabbr_ass,
                                   classificazioneCnd, tipologiaDm, isIscrittoRepertorio
                            FROM medical_devices
                            """.trimIndent(),
                            null
                        ).use { cursor ->
                            while (cursor.moveToNext()) {
                                if (importedDevices % RDM_PROGRESS_STEP == 0) {
                                    coroutineContext.ensureActive()
                                }
                                stmt.clearBindings()
                                stmt.bindString(1, cursor.getString(0))
                                stmt.bindString(2, cursor.getString(1))
                                if (cursor.isNull(2)) {
                                    stmt.bindNull(3)
                                } else {
                                    stmt.bindLong(3, cursor.getLong(2))
                                }
                                stmt.bindNullableString(4, cursor, 3)
                                stmt.bindNullableString(5, cursor, 4)
                                stmt.bindNullableString(6, cursor, 5)
                                stmt.bindLong(7, cursor.getLong(6))
                                stmt.executeInsert()
                                importedDevices++
                                if (importedDevices % RDM_PROGRESS_STEP == 0) {
                                    onImportProgress?.invoke(importedDevices, incomingCount)
                                }
                            }
                        }
                    }

                    database.catalogMetadataDao().setMetadata(
                        CatalogMetadataEntity(
                            key = metadataKey,
                            timestamp = System.currentTimeMillis(),
                            count = incomingCount,
                            version = artifact.version.takeIf { it.isNotBlank() },
                            sha256 = artifact.sha256.lowercase()
                        )
                    )
                }

                onImportProgress?.invoke(incomingCount, incomingCount)
                incomingCount
            }
        } finally {
            incomingFile.delete()
        }
    }

    internal fun decompressGzipWithLimit(
        gzipFile: File,
        destFile: File,
        expectedUncompressedBytes: Long
    ) {
        if (destFile.exists()) destFile.delete()
        val maxAllowedBytes = if (expectedUncompressedBytes > 0L) {
            (expectedUncompressedBytes + DECOMPRESSION_HEADROOM_BYTES).coerceAtMost(HARD_MAX_UNCOMPRESSED_BYTES)
        } else {
            HARD_MAX_UNCOMPRESSED_BYTES
        }

        val buffer = ByteArray(BUFFER_SIZE)
        var totalWritten = 0L

        GZIPInputStream(BufferedInputStream(FileInputStream(gzipFile), BUFFER_SIZE), BUFFER_SIZE).use { gzIn ->
            FileOutputStream(destFile).use { out ->
                while (true) {
                    val read = gzIn.read(buffer)
                    if (read == -1) break
                    totalWritten += read
                    if (totalWritten > maxAllowedBytes) {
                        throw IOException(
                            "Decompressione annullata: dimensione file oltre il limite di sicurezza ($maxAllowedBytes byte)"
                        )
                    }
                    out.write(buffer, 0, read)
                }
                out.flush()
            }
        }

        if (totalWritten <= 0L) {
            throw IOException("Archivio SQLite decompresso vuoto")
        }
    }

    private data class ValidatedSnapshot(
        val db: SQLiteDatabase,
        val recordCount: Int
    ) : AutoCloseable {
        override fun close() {
            db.close()
        }
    }

    private fun openValidatedSnapshot(
        incomingFile: File,
        expectedCatalogType: String,
        expectedSchemaVersion: Int,
        countTable: String,
        catalogDisplayName: String,
        previousCount: Int
    ): ValidatedSnapshot {
        val db = try {
            SQLiteDatabase.openDatabase(
                incomingFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            )
        } catch (e: Exception) {
            throw IOException("Impossibile aprire lo snapshot SQLite $catalogDisplayName: ${e.message}", e)
        }

        try {
            // 1. SQLite structural quick check
            db.rawQuery("PRAGMA quick_check", null).use { cursor ->
                if (!cursor.moveToFirst() || !cursor.getString(0).equals("ok", ignoreCase = true)) {
                    throw IOException("Controllo integrità SQLite fallito per $catalogDisplayName")
                }
            }

            // 2. Verify snapshot_info metadata
            val info = mutableMapOf<String, String>()
            db.rawQuery("SELECT key, value FROM snapshot_info", null).use { cursor ->
                while (cursor.moveToNext()) {
                    info[cursor.getString(0)] = cursor.getString(1)
                }
            }

            val actualType = info["catalog_type"]
            if (actualType != expectedCatalogType) {
                throw IOException(
                    "Tipo snapshot non corrispondente: atteso '$expectedCatalogType', trovato '$actualType'"
                )
            }
            val actualSchema = info["schema_version"]?.toIntOrNull()
            if (actualSchema != expectedSchemaVersion) {
                throw IOException(
                    "Schema snapshot $catalogDisplayName v$actualSchema non supportato (atteso v$expectedSchemaVersion). " +
                        "Aggiorna FarmaFacile."
                )
            }

            // 3. Validate row count against 80% retention threshold
            val incomingCount = db.rawQuery("SELECT COUNT(*) FROM $countTable", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
            CatalogImportValidator.validateImportedCount(
                catalogName = catalogDisplayName,
                importedCount = incomingCount,
                previousCount = previousCount
            )
            return ValidatedSnapshot(db, incomingCount)
        } catch (e: Exception) {
            db.close()
            throw e
        }
    }

    private fun SupportSQLiteStatement.bindNullableString(
        bindIndex: Int,
        cursor: Cursor,
        columnIndex: Int
    ) {
        if (cursor.isNull(columnIndex)) {
            bindNull(bindIndex)
        } else {
            bindString(bindIndex, cursor.getString(columnIndex))
        }
    }
}
