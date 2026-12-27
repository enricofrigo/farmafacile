package eu.frigo.farmafacile.data.local.aifa

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import eu.frigo.farmafacile.domain.model.MedicalDevice
import kotlinx.coroutines.flow.Flow

@Dao
interface MedicalDeviceDao {

    @Query(
        """
        SELECT d.rdmId, d.denominazioneCommerciale, m.name AS fabbricante,
               d.cod_catalogo_fabbr_ass, d.classificazioneCnd, c.descrizioneCnd,
               d.tipologiaDm, d.isIscrittoRepertorio
        FROM medical_devices d
        LEFT JOIN rdm_manufacturers m ON d.manufacturerId = m.id
        LEFT JOIN rdm_cnd c ON d.classificazioneCnd = c.classificazioneCnd
        WHERE d.rdmId = :rdmId
        LIMIT 1
        """
    )
    suspend fun getByRdmId(rdmId: String): MedicalDeviceTuple?

    @Query(
        """
        SELECT d.rdmId, d.denominazioneCommerciale, m.name AS fabbricante,
               d.cod_catalogo_fabbr_ass, d.classificazioneCnd, c.descrizioneCnd,
               d.tipologiaDm, d.isIscrittoRepertorio
        FROM medical_devices d
        LEFT JOIN rdm_manufacturers m ON d.manufacturerId = m.id
        LEFT JOIN rdm_cnd c ON d.classificazioneCnd = c.classificazioneCnd
        WHERE d.cod_catalogo_fabbr_ass = :catalogCode
           OR d.cod_catalogo_fabbr_ass LIKE :catalogCode || ';%'
           OR ';' || REPLACE(d.cod_catalogo_fabbr_ass, '; ', ';') || ';' LIKE '%;' || :catalogCode || ';%'
        LIMIT 1
        """
    )
    suspend fun getByCatalogCode(catalogCode: String): MedicalDeviceTuple?

    @Query(
        """
        SELECT d.rdmId, d.denominazioneCommerciale, m.name AS fabbricante,
               d.cod_catalogo_fabbr_ass, d.classificazioneCnd, c.descrizioneCnd,
               d.tipologiaDm, d.isIscrittoRepertorio
        FROM medical_devices d
        LEFT JOIN rdm_manufacturers m ON d.manufacturerId = m.id
        LEFT JOIN rdm_cnd c ON d.classificazioneCnd = c.classificazioneCnd
        WHERE d.rdmId = :code
           OR d.cod_catalogo_fabbr_ass = :code
           OR d.cod_catalogo_fabbr_ass LIKE :code || ';%'
           OR REPLACE(REPLACE(REPLACE(REPLACE(d.cod_catalogo_fabbr_ass, ' ', ''), '-', ''), '/', ''), '.', '') = :cleanCode
        LIMIT 1
        """
    )
    suspend fun findByCode(
        code: String,
        cleanCode: String = code.replace(" ", "").replace("-", "").replace("/", "").replace(".", "")
    ): MedicalDeviceTuple?

    @Query(
        """
        SELECT d.rdmId, d.denominazioneCommerciale, m.name AS fabbricante,
               d.cod_catalogo_fabbr_ass, d.classificazioneCnd, c.descrizioneCnd,
               d.tipologiaDm, d.isIscrittoRepertorio
        FROM medical_devices d
        LEFT JOIN rdm_manufacturers m ON d.manufacturerId = m.id
        LEFT JOIN rdm_cnd c ON d.classificazioneCnd = c.classificazioneCnd
        WHERE d.denominazioneCommerciale LIKE '%' || :query || '%'
           OR m.name LIKE '%' || :query || '%'
           OR d.rdmId LIKE '%' || :query || '%'
           OR d.cod_catalogo_fabbr_ass LIKE '%' || :query || '%'
           OR d.classificazioneCnd LIKE '%' || :query || '%'
        LIMIT :limit
        """
    )
    suspend fun searchDevices(query: String, limit: Int = 50): List<MedicalDeviceTuple>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertManufacturers(manufacturers: List<RdmManufacturerEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCnd(cndList: List<RdmCndEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDevices(devices: List<MedicalDeviceEntity>)

    @Query("SELECT COALESCE(MAX(id), 0) FROM rdm_manufacturers")
    suspend fun maxManufacturerId(): Int

    @Query("SELECT id FROM rdm_manufacturers WHERE name = :name LIMIT 1")
    suspend fun getManufacturerIdByName(name: String): Int?

    @Transaction
    suspend fun upsertDevices(devices: List<MedicalDevice>) {
        if (devices.isEmpty()) return
        val manufacturerIds = LinkedHashMap<String, Int>()
        val newManufacturers = ArrayList<RdmManufacturerEntity>()
        var nextId = maxManufacturerId()
        val cndMap = LinkedHashMap<String, RdmCndEntity>()
        val deviceEntities = ArrayList<MedicalDeviceEntity>(devices.size)

        for (device in devices) {
            val mfgName = device.fabbricante?.trim()?.takeIf { it.isNotEmpty() }
            val mfgId = if (mfgName != null) {
                manufacturerIds.getOrPut(mfgName) {
                    getManufacturerIdByName(mfgName) ?: (++nextId).also { id ->
                        newManufacturers.add(RdmManufacturerEntity(id = id, name = mfgName))
                    }
                }
            } else {
                null
            }

            val cndCode = device.classificazioneCnd?.trim()?.takeIf { it.isNotEmpty() }
            if (cndCode != null) {
                val existing = cndMap[cndCode]
                if (existing == null || existing.descrizioneCnd.isNullOrBlank()) {
                    cndMap[cndCode] = RdmCndEntity(
                        classificazioneCnd = cndCode,
                        descrizioneCnd = device.descrizioneCnd?.trim()?.takeIf { it.isNotEmpty() }
                            ?: existing?.descrizioneCnd
                    )
                }
            }

            deviceEntities.add(
                MedicalDeviceEntity(
                    rdmId = device.rdmId,
                    denominazioneCommerciale = device.denominazioneCommerciale,
                    manufacturerId = mfgId,
                    codCatalogoFabbrAss = device.codCatalogoFabbrAss,
                    classificazioneCnd = cndCode,
                    tipologiaDm = device.tipologiaDm,
                    isIscrittoRepertorio = device.isIscrittoRepertorio
                )
            )
        }

        if (newManufacturers.isNotEmpty()) insertManufacturers(newManufacturers)
        if (cndMap.isNotEmpty()) insertCnd(cndMap.values.toList())
        insertDevices(deviceEntities)
    }

    @Query("SELECT COUNT(*) FROM medical_devices")
    fun count(): Flow<Int>

    @Query("SELECT COUNT(*) FROM medical_devices")
    suspend fun countSync(): Int
}
