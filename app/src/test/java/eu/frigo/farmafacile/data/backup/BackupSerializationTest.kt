package eu.frigo.farmafacile.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupSerializationTest {

    @Test
    fun `round-trip preserves lists, medicines, PAO, dosage schedule JSON, and dose logs`() {
        val payload = BackupPayload(
            schemaVersion = BackupPayload.CURRENT_SCHEMA_VERSION,
            dbVersion = 4,
            exportedAtEpochMillis = 1734790000000L,
            lists = listOf(
                BackupMedicineList(
                    id = "home",
                    name = "Casa",
                    description = "Armadietto bagno",
                    createdAt = 100L,
                    updatedAt = 200L
                )
            ),
            medicines = listOf(
                BackupUserMedicine(
                    id = "med-1",
                    listId = "home",
                    name = "Tachipirina 1000",
                    activeIngredient = "Paracetamolo",
                    aic = "012745142",
                    expiryDate = "2028-06-30",
                    openedDate = "2026-12-01",
                    paoDays = 30,
                    lotNumber = "L1234",
                    serialNumber = "S9999",
                    quantity = 12,
                    notes = "Dopo i pasti",
                    localLeafletPdfPath = "abc123.pdf",
                    dosageScheduleJson = """{"times":["08:00","20:00"],"isActive":true}""",
                    createdAt = 100L,
                    updatedAt = 200L
                )
            ),
            doseLogs = listOf(
                BackupDoseLog(
                    id = "log-1",
                    medicineId = "med-1",
                    medicineName = "Tachipirina 1000",
                    scheduledTime = "2026-12-21T08:00",
                    actionTime = 1734764400000L,
                    status = "TAKEN",
                    createdAt = 1734764400000L
                )
            )
        )

        val encoded = BackupSerializer.encode(payload)
        val decoded = BackupSerializer.decodeAndValidate(encoded).getOrThrow()

        assertEquals(payload, decoded)
    }

    @Test
    fun `legacy payload with missing optional fields and unknown keys decodes cleanly`() {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "unknownFutureHint": "ignored",
              "lists": [{"id": "l1", "name": "Viaggio"}],
              "medicines": [{"id": "m1", "listId": "l1", "name": "Oki"}],
              "doseLogs": []
            }
        """.trimIndent()

        val decoded = BackupSerializer.decodeAndValidate(legacyJson).getOrThrow()
        assertEquals(1, decoded.lists.size)
        assertEquals("Viaggio", decoded.lists.first().name)
        assertEquals(1, decoded.medicines.first().quantity)
        assertFalse(decoded.medicines.first().isDeleted)
    }

    @Test
    fun `corrupted JSON and blank input are rejected`() {
        assertTrue(BackupSerializer.decodeAndValidate("").isFailure)
        assertTrue(BackupSerializer.decodeAndValidate("{not valid json").isFailure)
    }

    @Test
    fun `future incompatible schemaVersion is rejected`() {
        val futureJson = """
            {
              "schemaVersion": 99,
              "lists": [],
              "medicines": [],
              "doseLogs": []
            }
        """.trimIndent()

        val result = BackupSerializer.decodeAndValidate(futureJson)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("schema 99") == true)
    }

    @Test
    fun `medicine referencing missing list is rejected`() {
        val danglingJson = """
            {
              "schemaVersion": 1,
              "lists": [{"id": "l1", "name": "Casa"}],
              "medicines": [{"id": "m1", "listId": "non-existent", "name": "Plasil"}],
              "doseLogs": []
            }
        """.trimIndent()

        assertTrue(BackupSerializer.decodeAndValidate(danglingJson).isFailure)
    }

    @Test
    fun `sanitizeBackupFileName blocks path traversal and enforces ffb extension while keeping legacy json`() {
        assertEquals("evil.ffb", BackupSerializer.sanitizeBackupFileName("../../etc/evil"))
        assertEquals("backup.json", BackupSerializer.sanitizeBackupFileName("C:\\temp\\..\\backup.json"))
        assertEquals("backup.ffb", BackupSerializer.sanitizeBackupFileName("C:\\temp\\..\\backup.ffb"))
        assertEquals("farmafacile_backup.ffb", BackupSerializer.sanitizeBackupFileName(".../"))
        assertEquals("my_backup1.ffb", BackupSerializer.sanitizeBackupFileName("my backup\u00001"))
    }
}
