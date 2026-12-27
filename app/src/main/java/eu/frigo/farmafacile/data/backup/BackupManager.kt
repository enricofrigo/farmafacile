package eu.frigo.farmafacile.data.backup

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase
import eu.frigo.farmafacile.data.local.user.RoomUserDatabaseTransactionRunner
import eu.frigo.farmafacile.data.local.user.UserDatabaseTransactionRunner
import eu.frigo.farmafacile.di.IoDispatcher
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles explicit, local-only JSON backup export and atomic restore via Storage Access Framework.
 * Excludes public AIFA/RDM catalogs and never invokes `Runtime.exit(0)`.
 */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val userDatabase: MedTrackUserDatabase,
    private val transactionRunner: UserDatabaseTransactionRunner,
    private val reminderScheduler: ReminderScheduler,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) {
    constructor(
        context: Context,
        userDatabase: MedTrackUserDatabase,
        reminderScheduler: ReminderScheduler,
        ioDispatcher: CoroutineDispatcher
    ) : this(
        context = context,
        userDatabase = userDatabase,
        transactionRunner = RoomUserDatabaseTransactionRunner(userDatabase),
        reminderScheduler = reminderScheduler,
        ioDispatcher = ioDispatcher
    )

    suspend fun exportToJson(): String = withContext(ioDispatcher) {
        val lists = userDatabase.medicineListDao().getAllListsSync()
        val medicines = userDatabase.userMedicineDao().getAllMedicinesSync()
        val doseLogs = userDatabase.doseLogDao().getAllLogsSync()

        val payload = BackupPayload(
            schemaVersion = BackupPayload.CURRENT_SCHEMA_VERSION,
            dbVersion = MedTrackUserDatabase.DB_VERSION,
            exportedAtEpochMillis = System.currentTimeMillis(),
            lists = lists.map(BackupMedicineList::fromEntity),
            medicines = medicines.map(BackupUserMedicine::fromEntity),
            doseLogs = doseLogs.map(BackupDoseLog::fromEntity)
        )
        BackupSerializer.encode(payload)
    }

    suspend fun exportToUri(uri: Uri): Result<BackupSummary> = withContext(ioDispatcher) {
        runCatching {
            val lists = userDatabase.medicineListDao().getAllListsSync()
            val medicines = userDatabase.userMedicineDao().getAllMedicinesSync()
            val doseLogs = userDatabase.doseLogDao().getAllLogsSync()

            val payload = BackupPayload(
                schemaVersion = BackupPayload.CURRENT_SCHEMA_VERSION,
                dbVersion = MedTrackUserDatabase.DB_VERSION,
                exportedAtEpochMillis = System.currentTimeMillis(),
                lists = lists.map(BackupMedicineList::fromEntity),
                medicines = medicines.map(BackupUserMedicine::fromEntity),
                doseLogs = doseLogs.map(BackupDoseLog::fromEntity)
            )
            val json = BackupSerializer.encode(payload)

            val outputStream = context.contentResolver.openOutputStream(uri, "wt")
                ?: throw IllegalStateException("Impossibile aprire il file di destinazione per il backup.")
            outputStream.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            BackupSummary(
                listCount = lists.size,
                medicineCount = medicines.size,
                doseLogCount = doseLogs.size
            )
        }
    }

    suspend fun importFromJson(rawJson: String): Result<BackupSummary> = withContext(ioDispatcher) {
        val payload = BackupSerializer.decodeAndValidate(rawJson).getOrElse {
            return@withContext Result.failure(it)
        }
        runCatching {
            transactionRunner.runInTransaction {
                userDatabase.doseLogDao().clearAll()
                userDatabase.userMedicineDao().clearAll()
                userDatabase.medicineListDao().clearAll()

                userDatabase.medicineListDao().insertOrUpdateBatch(payload.lists.map { it.toEntity() })
                userDatabase.userMedicineDao().insertOrUpdateBatch(payload.medicines.map { it.toEntity() })
                userDatabase.doseLogDao().insertLogsBatch(payload.doseLogs.map { it.toEntity() })
            }
            reminderScheduler.reconcileAll()
            BackupSummary(
                listCount = payload.lists.size,
                medicineCount = payload.medicines.size,
                doseLogCount = payload.doseLogs.size
            )
        }
    }

    suspend fun importFromUri(uri: Uri): Result<BackupSummary> = withContext(ioDispatcher) {
        val rawJson = runCatching {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Impossibile leggere il file di backup selezionato.")
            inputStream.use { input -> readUtf8Bounded(input, MAX_BACKUP_BYTES) }
        }.getOrElse {
            return@withContext Result.failure(it)
        }
        importFromJson(rawJson)
    }

    private fun readUtf8Bounded(input: java.io.InputStream, maxBytes: Long): String {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("Il file di backup supera il limite massimo consentito (50 MB).")
            }
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    companion object {
        const val MAX_BACKUP_BYTES = 50L * 1024L * 1024L
        const val DEFAULT_BACKUP_FILENAME = "farmafacile_backup.ffb"
    }
}
