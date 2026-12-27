package eu.frigo.farmafacile.data.repository

import eu.frigo.farmafacile.domain.model.MedicineList
import eu.frigo.farmafacile.domain.repository.MedicineListRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.first
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ensures the initial "Casa" list is created AND selected as the default startup list
 * on first app launch, while respecting any subsequent user choice (e.g. unsetting or
 * deleting the default list).
 */
@Singleton
class DefaultListInitializer @Inject constructor(
    private val listRepository: MedicineListRepository,
    private val settingsRepository: SettingsRepository
) {
    suspend fun ensureInitializedAndResolveDefaultListId(): String? {
        val alreadyInitialized = settingsRepository.hasInitializedDefaultList().first()
        if (!alreadyInitialized) {
            val existingLists = listRepository.getAllLists().first()
            val targetList = if (existingLists.isEmpty()) {
                val created = MedicineList(
                    id = UUID.randomUUID().toString(),
                    name = "Casa",
                    description = "Armadietto farmaci principale"
                )
                listRepository.insertOrUpdateList(created)
                created
            } else {
                existingLists.first()
            }

            val currentDefault = settingsRepository.getDefaultListId().first()
            if (currentDefault.isNullOrBlank()) {
                settingsRepository.setDefaultListId(targetList.id)
            }
            settingsRepository.setDefaultListInitialized(true)
        }

        val defaultListId = settingsRepository.getDefaultListId().first()
        return if (!defaultListId.isNullOrBlank() && listRepository.getListById(defaultListId) != null) {
            defaultListId
        } else {
            null
        }
    }
}
