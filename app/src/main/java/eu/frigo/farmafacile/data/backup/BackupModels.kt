package eu.frigo.farmafacile.data.backup

import eu.frigo.farmafacile.data.local.user.DoseLogEntity
import eu.frigo.farmafacile.data.local.user.MedTrackUserDatabase
import eu.frigo.farmafacile.data.local.user.MedicineListEntity
import eu.frigo.farmafacile.data.local.user.UserMedicineEntity
import kotlinx.serialization.Serializable

/**
 * Compile-time serializable payload for local JSON backup/restore.
 * Uses `kotlinx.serialization` to remain 100% reflection-free under R8.
 */
@Serializable
data class BackupPayload(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val dbVersion: Int = MedTrackUserDatabase.DB_VERSION,
    val exportedAtEpochMillis: Long = System.currentTimeMillis(),
    val lists: List<BackupMedicineList> = emptyList(),
    val medicines: List<BackupUserMedicine> = emptyList(),
    val doseLogs: List<BackupDoseLog> = emptyList()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

@Serializable
data class BackupMedicineList(
    val id: String,
    val name: String,
    val description: String? = null,
    val isShared: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    fun toEntity(): MedicineListEntity = MedicineListEntity(
        id = id,
        name = name,
        description = description,
        isShared = isShared,
        driveFileId = null,
        driveFolderName = null,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    companion object {
        fun fromEntity(entity: MedicineListEntity): BackupMedicineList = BackupMedicineList(
            id = entity.id,
            name = entity.name,
            description = entity.description,
            isShared = entity.isShared,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt
        )
    }
}

@Serializable
data class BackupUserMedicine(
    val id: String,
    val listId: String,
    val name: String,
    val activeIngredient: String? = null,
    val aic: String? = null,
    val expiryDate: String? = null,
    val openedDate: String? = null,
    val paoDays: Int? = null,
    val lotNumber: String? = null,
    val serialNumber: String? = null,
    val quantity: Int = 1,
    val notes: String? = null,
    val leafletUrl: String? = null,
    val localLeafletPdfPath: String? = null,
    val dosageScheduleJson: String? = null,
    val isManualEntry: Boolean = false,
    val isDeleted: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    fun toEntity(): UserMedicineEntity = UserMedicineEntity(
        id = id,
        listId = listId,
        name = name,
        activeIngredient = activeIngredient,
        aic = aic,
        expiryDate = expiryDate,
        openedDate = openedDate,
        paoDays = paoDays,
        lotNumber = lotNumber,
        serialNumber = serialNumber,
        quantity = quantity,
        notes = notes,
        leafletUrl = leafletUrl,
        localLeafletPdfPath = localLeafletPdfPath,
        dosageScheduleJson = dosageScheduleJson,
        isManualEntry = isManualEntry,
        isDeleted = isDeleted,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    companion object {
        fun fromEntity(entity: UserMedicineEntity): BackupUserMedicine = BackupUserMedicine(
            id = entity.id,
            listId = entity.listId,
            name = entity.name,
            activeIngredient = entity.activeIngredient,
            aic = entity.aic,
            expiryDate = entity.expiryDate,
            openedDate = entity.openedDate,
            paoDays = entity.paoDays,
            lotNumber = entity.lotNumber,
            serialNumber = entity.serialNumber,
            quantity = entity.quantity,
            notes = entity.notes,
            leafletUrl = entity.leafletUrl,
            localLeafletPdfPath = entity.localLeafletPdfPath,
            dosageScheduleJson = entity.dosageScheduleJson,
            isManualEntry = entity.isManualEntry,
            isDeleted = entity.isDeleted,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt
        )
    }
}

@Serializable
data class BackupDoseLog(
    val id: String,
    val medicineId: String,
    val medicineName: String,
    val scheduledTime: String,
    val actionTime: Long? = null,
    val status: String = "PENDING",
    val createdAt: Long = 0L
) {
    fun toEntity(): DoseLogEntity = DoseLogEntity(
        id = id,
        medicineId = medicineId,
        medicineName = medicineName,
        scheduledTime = scheduledTime,
        actionTime = actionTime,
        status = status,
        createdAt = createdAt
    )

    companion object {
        fun fromEntity(entity: DoseLogEntity): BackupDoseLog = BackupDoseLog(
            id = entity.id,
            medicineId = entity.medicineId,
            medicineName = entity.medicineName,
            scheduledTime = entity.scheduledTime,
            actionTime = entity.actionTime,
            status = entity.status,
            createdAt = entity.createdAt
        )
    }
}

data class BackupSummary(
    val listCount: Int,
    val medicineCount: Int,
    val doseLogCount: Int
)
