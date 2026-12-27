package eu.frigo.farmafacile.data.local.aifa

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import eu.frigo.farmafacile.domain.model.AifaMedicine
import kotlinx.coroutines.flow.Flow

@Dao
interface AifaMedicineDao {

    @Query(
        """
        SELECT p.aic, d.denominazione, p.descrizione, d.principioAttivo, d.ditta,
               p.forma, d.codiceAtc, d.linkBugiardino, d.linkRcp,
               p.statoAmministrativo, p.fornitura
        FROM aifa_packages p
        INNER JOIN aifa_drugs d ON p.codFarmaco = d.codFarmaco
        WHERE p.aic = :aic
        LIMIT 1
        """
    )
    suspend fun getByAic(aic: String): AifaMedicineTuple?

    @Query(
        """
        SELECT p.aic, d.denominazione, p.descrizione, d.principioAttivo, d.ditta,
               p.forma, d.codiceAtc, d.linkBugiardino, d.linkRcp,
               p.statoAmministrativo, p.fornitura
        FROM aifa_packages p
        INNER JOIN aifa_drugs d ON p.codFarmaco = d.codFarmaco
        WHERE p.codFarmaco = :aic6
        ORDER BY p.aic ASC
        LIMIT 1
        """
    )
    suspend fun getByAic6Prefix(aic6: String): AifaMedicineTuple?

    @Query(
        """
        SELECT p.aic, d.denominazione, p.descrizione, d.principioAttivo, d.ditta,
               p.forma, d.codiceAtc, d.linkBugiardino, d.linkRcp,
               p.statoAmministrativo, p.fornitura
        FROM aifa_packages p
        INNER JOIN aifa_drugs d ON p.codFarmaco = d.codFarmaco
        WHERE d.denominazione LIKE '%' || :query || '%'
           OR d.principioAttivo LIKE '%' || :query || '%'
           OR p.aic LIKE '%' || :query || '%'
        LIMIT :limit
        """
    )
    suspend fun searchMedicines(query: String, limit: Int = 50): List<AifaMedicineTuple>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDrugs(drugs: List<AifaDrugEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPackages(packages: List<AifaPackageEntity>)

    @Transaction
    suspend fun upsertMedicines(medicines: List<AifaMedicine>) {
        if (medicines.isEmpty()) return
        val drugs = LinkedHashMap<String, AifaDrugEntity>()
        val packages = ArrayList<AifaPackageEntity>(medicines.size)
        for (med in medicines) {
            val normalizedAic = med.aic.trim().padStart(9, '0')
            val codFarmaco = normalizedAic.take(6)
            if (codFarmaco !in drugs) {
                drugs[codFarmaco] = AifaDrugEntity(
                    codFarmaco = codFarmaco,
                    denominazione = med.denominazione,
                    principioAttivo = med.principioAttivo,
                    ditta = med.ditta,
                    codiceAtc = med.codiceAtc,
                    linkBugiardino = med.linkBugiardino,
                    linkRcp = med.linkRcp
                )
            }
            packages.add(
                AifaPackageEntity(
                    aic = normalizedAic,
                    codFarmaco = codFarmaco,
                    descrizione = med.descrizione,
                    forma = med.forma,
                    statoAmministrativo = med.statoAmministrativo,
                    fornitura = med.fornitura
                )
            )
        }
        insertDrugs(drugs.values.toList())
        insertPackages(packages)
    }

    @Query("SELECT COUNT(*) FROM aifa_packages")
    fun count(): Flow<Int>

    @Query("SELECT COUNT(*) FROM aifa_packages")
    suspend fun countSync(): Int
}
