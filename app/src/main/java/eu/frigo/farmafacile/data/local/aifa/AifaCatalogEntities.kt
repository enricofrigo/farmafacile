package eu.frigo.farmafacile.data.local.aifa

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import eu.frigo.farmafacile.domain.model.AifaMedicine

@Entity(
    tableName = "aifa_drugs",
    indices = [
        Index(value = ["denominazione"]),
        Index(value = ["principioAttivo"])
    ]
)
data class AifaDrugEntity(
    @PrimaryKey val codFarmaco: String, // 6-digit AIC drug prefix (e.g. "000367")
    val denominazione: String,
    val principioAttivo: String?,
    val ditta: String?,
    val codiceAtc: String?,
    val linkBugiardino: String?,
    val linkRcp: String?
)

@Entity(
    tableName = "aifa_packages",
    indices = [
        Index(value = ["codFarmaco"])
    ]
)
data class AifaPackageEntity(
    @PrimaryKey val aic: String, // 9-digit Italian AIC code (e.g. "000367045")
    val codFarmaco: String,
    val descrizione: String,
    val forma: String?,
    val statoAmministrativo: String?,
    val fornitura: String?
)

data class AifaMedicineTuple(
    @ColumnInfo(name = "aic") val aic: String,
    @ColumnInfo(name = "denominazione") val denominazione: String,
    @ColumnInfo(name = "descrizione") val descrizione: String,
    @ColumnInfo(name = "principioAttivo") val principioAttivo: String?,
    @ColumnInfo(name = "ditta") val ditta: String?,
    @ColumnInfo(name = "forma") val forma: String?,
    @ColumnInfo(name = "codiceAtc") val codiceAtc: String?,
    @ColumnInfo(name = "linkBugiardino") val linkBugiardino: String?,
    @ColumnInfo(name = "linkRcp") val linkRcp: String?,
    @ColumnInfo(name = "statoAmministrativo") val statoAmministrativo: String?,
    @ColumnInfo(name = "fornitura") val fornitura: String?
) {
    fun toDomain() = AifaMedicine(
        aic = aic,
        denominazione = denominazione,
        descrizione = descrizione,
        principioAttivo = principioAttivo,
        ditta = ditta,
        forma = forma,
        codiceAtc = codiceAtc,
        linkBugiardino = linkBugiardino,
        linkRcp = linkRcp,
        statoAmministrativo = statoAmministrativo,
        fornitura = fornitura
    )
}
