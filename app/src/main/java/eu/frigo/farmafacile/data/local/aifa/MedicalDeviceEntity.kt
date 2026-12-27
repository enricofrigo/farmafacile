package eu.frigo.farmafacile.data.local.aifa

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import eu.frigo.farmafacile.domain.model.MedicalDevice

@Entity(
    tableName = "rdm_manufacturers",
    indices = [
        Index(value = ["name"], unique = true)
    ]
)
data class RdmManufacturerEntity(
    @PrimaryKey val id: Int,
    val name: String
)

@Entity(tableName = "rdm_cnd")
data class RdmCndEntity(
    @PrimaryKey val classificazioneCnd: String,
    val descrizioneCnd: String?
)

@Entity(
    tableName = "medical_devices",
    indices = [
        Index(value = ["cod_catalogo_fabbr_ass"]),
        Index(value = ["denominazioneCommerciale"]),
        Index(value = ["classificazioneCnd"]),
        Index(value = ["manufacturerId"])
    ]
)
data class MedicalDeviceEntity(
    @PrimaryKey val rdmId: String, // progressivo_dm_ass (e.g. "1221")
    val denominazioneCommerciale: String,
    val manufacturerId: Int?,
    @ColumnInfo(name = "cod_catalogo_fabbr_ass") val codCatalogoFabbrAss: String?,
    val classificazioneCnd: String?,
    val tipologiaDm: String?,
    val isIscrittoRepertorio: Boolean
)

data class MedicalDeviceTuple(
    @ColumnInfo(name = "rdmId") val rdmId: String,
    @ColumnInfo(name = "denominazioneCommerciale") val denominazioneCommerciale: String,
    @ColumnInfo(name = "fabbricante") val fabbricante: String?,
    @ColumnInfo(name = "cod_catalogo_fabbr_ass") val codCatalogoFabbrAss: String?,
    @ColumnInfo(name = "classificazioneCnd") val classificazioneCnd: String?,
    @ColumnInfo(name = "descrizioneCnd") val descrizioneCnd: String?,
    @ColumnInfo(name = "tipologiaDm") val tipologiaDm: String?,
    @ColumnInfo(name = "isIscrittoRepertorio") val isIscrittoRepertorio: Boolean
) {
    fun toDomain() = MedicalDevice(
        rdmId = rdmId,
        denominazioneCommerciale = denominazioneCommerciale,
        fabbricante = fabbricante,
        codCatalogoFabbrAss = codCatalogoFabbrAss,
        classificazioneCnd = classificazioneCnd,
        descrizioneCnd = descrizioneCnd,
        tipologiaDm = tipologiaDm,
        isIscrittoRepertorio = isIscrittoRepertorio
    )
}
