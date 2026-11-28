package eu.frigo.farmafacile.data.local.aifa

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "aifa_medicines_staging")
data class AifaMedicineStagingEntity(
    @PrimaryKey val aic: String,
    val denominazione: String,
    val descrizione: String,
    val principioAttivo: String?,
    val ditta: String?,
    val forma: String?,
    val codiceAtc: String?,
    val linkBugiardino: String?,
    val linkRcp: String?,
    val statoAmministrativo: String?,
    val fornitura: String?
) {
    companion object {
        fun fromLive(entity: AifaMedicineEntity) = AifaMedicineStagingEntity(
            aic = entity.aic,
            denominazione = entity.denominazione,
            descrizione = entity.descrizione,
            principioAttivo = entity.principioAttivo,
            ditta = entity.ditta,
            forma = entity.forma,
            codiceAtc = entity.codiceAtc,
            linkBugiardino = entity.linkBugiardino,
            linkRcp = entity.linkRcp,
            statoAmministrativo = entity.statoAmministrativo,
            fornitura = entity.fornitura
        )
    }
}

@Entity(tableName = "medical_devices_staging")
data class MedicalDeviceStagingEntity(
    @PrimaryKey val rdmId: String,
    val denominazioneCommerciale: String,
    val fabbricante: String?,
    @ColumnInfo(name = "cod_catalogo_fabbr_ass") val codCatalogoFabbrAss: String?,
    val classificazioneCnd: String?,
    val descrizioneCnd: String?,
    val tipologiaDm: String?,
    val isIscrittoRepertorio: Boolean
) {
    companion object {
        fun fromLive(entity: MedicalDeviceEntity) = MedicalDeviceStagingEntity(
            rdmId = entity.rdmId,
            denominazioneCommerciale = entity.denominazioneCommerciale,
            fabbricante = entity.fabbricante,
            codCatalogoFabbrAss = entity.codCatalogoFabbrAss,
            classificazioneCnd = entity.classificazioneCnd,
            descrizioneCnd = entity.descrizioneCnd,
            tipologiaDm = entity.tipologiaDm,
            isIscrittoRepertorio = entity.isIscrittoRepertorio
        )
    }
}
