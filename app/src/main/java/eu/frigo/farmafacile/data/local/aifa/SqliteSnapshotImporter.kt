package eu.frigo.farmafacile.data.local.aifa

import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.frigo.farmafacile.data.remote.catalog.CatalogArtifactDto
import eu.frigo.farmafacile.data.repository.CatalogImportValidator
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

/**
 * Decompresses, validates, and atomically imports pre-processed `.sqlite.gz` catalog snapshots
 * into [AifaCatalogDatabase] using SQLite `ATTACH DATABASE` inside a single transaction.
 *
 * Guarantees:
 * - The singleton Room [AifaCatalogDatabase] is never closed/reopened during updates.
 * - [eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase] is never touched.
 * - Decompression enforces an anti zip-bomb byte cap.
 * - `PRAGMA quick_check`, `snapshot_info` schema verification, and 80% record-retention threshold
 *   run BEFORE replacing live tables.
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
    }

    suspend fun importAifaSnapshot(
        gzipFile: File,
        artifact: CatalogArtifactDto,
        metadataKey: String,
        previousCount: Int
    ): Int = importMutex.withLock {
        val incomingFile = File(cacheDir, "incoming_aifa_snapshot.sqlite")
        try {
            decompressGzipWithLimit(gzipFile, incomingFile, artifact.uncompressedBytes)
            val incomingCount = validateIncomingDatabase(
                incomingFile = incomingFile,
                expectedCatalogType = "aifa",
                expectedSchemaVersion = AifaCatalogDatabase.AIFA_SNAPSHOT_SCHEMA_VERSION,
                countTable = "aifa_packages",
                catalogDisplayName = "AIFA",
                previousCount = previousCount
            )

            val db = database.openHelper.writableDatabase
            val escapedPath = DatabaseUtils.sqlEscapeString(incomingFile.absolutePath)
            db.execSQL("ATTACH DATABASE $escapedPath AS incoming")
            try {
                db.beginTransaction()
                try {
                    db.execSQL("DELETE FROM aifa_packages")
                    db.execSQL("DELETE FROM aifa_drugs")
                    db.execSQL(
                        """
                        INSERT INTO aifa_drugs
                            (codFarmaco, denominazione, principioAttivo, ditta, codiceAtc, linkBugiardino, linkRcp)
                        SELECT
                            codFarmaco, denominazione, principioAttivo, ditta, codiceAtc, linkBugiardino, linkRcp
                        FROM incoming.aifa_drugs
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT INTO aifa_packages
                            (aic, codFarmaco, descrizione, forma, statoAmministrativo, fornitura)
                        SELECT
                            aic, codFarmaco, descrizione, forma, statoAmministrativo, fornitura
                        FROM incoming.aifa_packages
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT OR REPLACE INTO catalog_metadata (`key`, timestamp, count, version, sha256)
                        VALUES (?, ?, ?, ?, ?)
                        """.trimIndent(),
                        arrayOf<Any?>(
                            metadataKey,
                            System.currentTimeMillis(),
                            incomingCount,
                            artifact.version.takeIf { it.isNotBlank() },
                            artifact.sha256.lowercase()
                        )
                    )
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } finally {
                runCatching { db.execSQL("DETACH DATABASE incoming") }
            }

            database.invalidationTracker.refreshVersionsAsync()
            incomingCount
        } finally {
            incomingFile.delete()
        }
    }

    suspend fun importRdmSnapshot(
        gzipFile: File,
        artifact: CatalogArtifactDto,
        metadataKey: String,
        previousCount: Int
    ): Int = importMutex.withLock {
        val incomingFile = File(cacheDir, "incoming_rdm_snapshot.sqlite")
        try {
            decompressGzipWithLimit(gzipFile, incomingFile, artifact.uncompressedBytes)
            val incomingCount = validateIncomingDatabase(
                incomingFile = incomingFile,
                expectedCatalogType = "rdm",
                expectedSchemaVersion = AifaCatalogDatabase.RDM_SNAPSHOT_SCHEMA_VERSION,
                countTable = "medical_devices",
                catalogDisplayName = "Dispositivi Medici",
                previousCount = previousCount
            )

            val db = database.openHelper.writableDatabase
            val escapedPath = DatabaseUtils.sqlEscapeString(incomingFile.absolutePath)
            db.execSQL("ATTACH DATABASE $escapedPath AS incoming")
            try {
                db.beginTransaction()
                try {
                    db.execSQL("DELETE FROM medical_devices")
                    db.execSQL("DELETE FROM rdm_manufacturers")
                    db.execSQL("DELETE FROM rdm_cnd")
                    db.execSQL(
                        """
                        INSERT INTO rdm_manufacturers (id, name)
                        SELECT id, name FROM incoming.rdm_manufacturers
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT INTO rdm_cnd (classificazioneCnd, descrizioneCnd)
                        SELECT classificazioneCnd, descrizioneCnd FROM incoming.rdm_cnd
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT INTO medical_devices
                            (rdmId, denominazioneCommerciale, manufacturerId, cod_catalogo_fabbr_ass,
                             classificazioneCnd, tipologiaDm, isIscrittoRepertorio)
                        SELECT
                            rdmId, denominazioneCommerciale, manufacturerId, cod_catalogo_fabbr_ass,
                            classificazioneCnd, tipologiaDm, isIscrittoRepertorio
                        FROM incoming.medical_devices
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT OR REPLACE INTO catalog_metadata (`key`, timestamp, count, version, sha256)
                        VALUES (?, ?, ?, ?, ?)
                        """.trimIndent(),
                        arrayOf<Any?>(
                            metadataKey,
                            System.currentTimeMillis(),
                            incomingCount,
                            artifact.version.takeIf { it.isNotBlank() },
                            artifact.sha256.lowercase()
                        )
                    )
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } finally {
                runCatching { db.execSQL("DETACH DATABASE incoming") }
            }

            database.invalidationTracker.refreshVersionsAsync()
            incomingCount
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

    private fun validateIncomingDatabase(
        incomingFile: File,
        expectedCatalogType: String,
        expectedSchemaVersion: Int,
        countTable: String,
        catalogDisplayName: String,
        previousCount: Int
    ): Int {
        val db = try {
            SQLiteDatabase.openDatabase(
                incomingFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            )
        } catch (e: Exception) {
            throw IOException("Impossibile aprire lo snapshot SQLite $catalogDisplayName: ${e.message}", e)
        }

        return db.use { sqlite ->
            // 1. SQLite structural quick check
            sqlite.rawQuery("PRAGMA quick_check", null).use { cursor ->
                if (!cursor.moveToFirst() || !cursor.getString(0).equals("ok", ignoreCase = true)) {
                    throw IOException("Controllo integrità SQLite fallito per $catalogDisplayName")
                }
            }

            // 2. Verify snapshot_info metadata
            val info = mutableMapOf<String, String>()
            sqlite.rawQuery("SELECT key, value FROM snapshot_info", null).use { cursor ->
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
            val incomingCount = sqlite.rawQuery("SELECT COUNT(*) FROM $countTable", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
            CatalogImportValidator.validateImportedCount(
                catalogName = catalogDisplayName,
                importedCount = incomingCount,
                previousCount = previousCount
            )
            incomingCount
        }
    }
}
