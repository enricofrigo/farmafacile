package eu.frigo.farmafacile.data.backup

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Pure Kotlin serializer & validator for local backup payloads.
 * Rejects corrupted JSON, unsupported future schema versions, and unsafe file names.
 */
object BackupSerializer {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(payload: BackupPayload): String = json.encodeToString(payload)

    fun decodeAndValidate(rawJson: String): Result<BackupPayload> = runCatching {
        if (rawJson.isBlank()) {
            throw IllegalArgumentException("Il file di backup è vuoto.")
        }
        val payload = json.decodeFromString<BackupPayload>(rawJson)
        if (payload.schemaVersion < 1) {
            throw IllegalArgumentException("Versione schema backup non valida: ${payload.schemaVersion}")
        }
        if (payload.schemaVersion > BackupPayload.CURRENT_SCHEMA_VERSION) {
            throw IllegalArgumentException(
                "Questo backup richiede una versione più recente dell'app (schema ${payload.schemaVersion})."
            )
        }
        val listIds = payload.lists.map { list ->
            require(list.id.isNotBlank()) { "Lista senza ID valido nel backup." }
            require(list.name.isNotBlank()) { "Lista senza nome valido nel backup." }
            list.id
        }.toSet()

        payload.medicines.forEach { med ->
            require(med.id.isNotBlank()) { "Prodotto senza ID valido nel backup." }
            require(med.listId in listIds) {
                "Riferimento a lista mancante (${med.listId}) per il prodotto '${med.name}'."
            }
        }
        payload.doseLogs.forEach { log ->
            require(log.id.isNotBlank()) { "Registrazione dose senza ID valido nel backup." }
            require(log.medicineId.isNotBlank()) { "Registrazione dose senza riferimento farmaco nel backup." }
        }
        payload
    }

    /**
     * Sanitizes a backup filename to prevent path traversal (`../`, `/`, `\`, null bytes).
     */
    fun sanitizeBackupFileName(rawName: String): String {
        val cleaned = rawName
            .replace("\u0000", "")
            .replace('\\', '/')
            .substringAfterLast('/')
            .trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.')
        val base = if (cleaned.isBlank()) "farmafacile_backup" else cleaned
        val safeName = if (
            base.endsWith(".ffb", ignoreCase = true) ||
            base.endsWith(".json", ignoreCase = true)
        ) {
            base
        } else {
            "$base.ffb"
        }
        return File(safeName).name
    }
}
