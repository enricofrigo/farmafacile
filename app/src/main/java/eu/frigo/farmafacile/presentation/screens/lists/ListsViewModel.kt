package eu.frigo.farmafacile.presentation.screens.lists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.frigo.farmafacile.core.utils.EffectiveExpiryCalculator
import eu.frigo.farmafacile.core.utils.ExpiryUrgencyLevel
import eu.frigo.farmafacile.domain.model.MedicineList
import eu.frigo.farmafacile.domain.model.SyncProgress
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.MedicineListRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class ListWithStats(
    val list: MedicineList,
    val totalCount: Int,
    val expiredCount: Int,
    val criticalCount: Int
)

data class ListsUiState(
    val lists: List<ListWithStats> = emptyList(),
    val defaultListId: String? = null,
    val autoOpenListId: String? = null,
    val isCatalogNeverDownloaded: Boolean = false,
    val isCatalogBannerDismissed: Boolean = false,
    val isCatalogOutdated: Boolean = false,
    val isCatalogSyncing: Boolean = false,
    val catalogSyncProgress: SyncProgress? = null,
    val catalogSyncStageLabel: String = "",
    val catalogTotalCount: Int = 0,
    val devicesTotalCount: Int = 0,
    val showCreateDialog: Boolean = false,
    val listPendingDeletion: MedicineList? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class ListsViewModel @Inject constructor(
    private val listRepository: MedicineListRepository,
    private val userMedicineRepository: UserMedicineRepository,
    private val aifaCatalogRepository: AifaCatalogRepository,
    private val medicalDeviceRepository: MedicalDeviceRepository,
    private val settingsRepository: SettingsRepository,
    private val reminderScheduler: ReminderScheduler
) : ViewModel() {

    private var hasHandledInitialAutoOpen = false
    private val _uiState = MutableStateFlow(ListsUiState())
    val uiState: StateFlow<ListsUiState> = combine(
        _uiState,
        listRepository.getAllLists(),
        userMedicineRepository.getAllActiveMedicines(),
        aifaCatalogRepository.getCatalogTotalCount(),
        medicalDeviceRepository.getDevicesTotalCount(),
        aifaCatalogRepository.getCatalogLastUpdatedTimestamp(),
        medicalDeviceRepository.getDevicesLastUpdatedTimestamp(),
        settingsRepository.isCatalogBannerDismissed(),
        settingsRepository.getDefaultListId()
    ) { params ->
        val state = params[0] as ListsUiState
        @Suppress("UNCHECKED_CAST")
        val lists = params[1] as List<MedicineList>
        @Suppress("UNCHECKED_CAST")
        val medicines = params[2] as List<eu.frigo.farmafacile.domain.model.UserMedicine>
        val catalogCount = params[3] as Int
        val devicesCount = params[4] as Int
        val aifaLastUpdated = params[5] as? Long
        val devicesLastUpdated = params[6] as? Long
        val bannerDismissed = params[7] as Boolean
        val defaultListId = params[8] as? String

        val listsWithStats = lists.map { list ->
            val listMeds = medicines.filter { it.listId == list.id }
            val expired = listMeds.count {
                EffectiveExpiryCalculator.calculate(it.expiryDate, it.openedDate, it.paoDays).status.level == ExpiryUrgencyLevel.EXPIRED
            }
            val critical = listMeds.count {
                EffectiveExpiryCalculator.calculate(it.expiryDate, it.openedDate, it.paoDays).status.level == ExpiryUrgencyLevel.CRITICAL
            }
            ListWithStats(
                list = list,
                totalCount = listMeds.size,
                expiredCount = expired,
                criticalCount = critical
            )
        }

        val neverDownloaded = aifaLastUpdated == null && devicesLastUpdated == null
        val outdatedThresholdMs = 45L * 24 * 60 * 60 * 1000
        val now = System.currentTimeMillis()
        val aifaOutdated = aifaLastUpdated != null && (now - aifaLastUpdated > outdatedThresholdMs)
        val devicesOutdated = devicesLastUpdated != null && (now - devicesLastUpdated > outdatedThresholdMs)

        // Emit one-shot auto-open only once per app launch when the configured default list exists
        if (!hasHandledInitialAutoOpen &&
            !defaultListId.isNullOrBlank() &&
            lists.any { it.id == defaultListId }
        ) {
            hasHandledInitialAutoOpen = true
            _uiState.update { it.copy(autoOpenListId = defaultListId) }
        }

        val effectiveAutoOpen = if (state.autoOpenListId != null) {
            state.autoOpenListId
        } else if (hasHandledInitialAutoOpen) {
            _uiState.value.autoOpenListId
        } else {
            null
        }

        state.copy(
            lists = listsWithStats,
            defaultListId = defaultListId,
            autoOpenListId = effectiveAutoOpen,
            catalogTotalCount = catalogCount,
            devicesTotalCount = devicesCount,
            isCatalogNeverDownloaded = neverDownloaded,
            isCatalogBannerDismissed = bannerDismissed,
            isCatalogOutdated = aifaOutdated || devicesOutdated
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ListsUiState())

    init {
        ensureDefaultListOnce()
    }

    fun dismissCatalogBanner() {
        viewModelScope.launch {
            settingsRepository.setCatalogBannerDismissed(true)
        }
    }

    fun toggleDefaultList(listId: String) {
        viewModelScope.launch {
            val currentDefault = settingsRepository.getDefaultListId().first()
            val newDefault = if (currentDefault == listId) null else listId
            settingsRepository.setDefaultListId(newDefault)
        }
    }

    fun consumeAutoOpenList() {
        _uiState.update { it.copy(autoOpenListId = null) }
    }

    private fun ensureDefaultListOnce() {
        viewModelScope.launch {
            val alreadyInitialized = settingsRepository.hasInitializedDefaultList().first()
            if (alreadyInitialized) return@launch

            val existingLists = listRepository.getAllLists().first()
            if (existingLists.isEmpty()) {
                listRepository.insertOrUpdateList(
                    MedicineList(
                        id = UUID.randomUUID().toString(),
                        name = "Casa",
                        description = "Armadietto farmaci principale"
                    )
                )
            }
            settingsRepository.setDefaultListInitialized(true)
        }
    }

    fun openCreateDialog() {
        _uiState.update { it.copy(showCreateDialog = true) }
    }

    fun closeCreateDialog() {
        _uiState.update { it.copy(showCreateDialog = false) }
    }

    fun createList(name: String, description: String?) {
        if (name.isBlank()) return
        viewModelScope.launch {
            listRepository.insertOrUpdateList(
                MedicineList(
                    name = name.trim(),
                    description = description?.trim()?.takeIf { it.isNotBlank() }
                )
            )
            closeCreateDialog()
        }
    }

    fun requestDeleteList(list: MedicineList) {
        _uiState.update { it.copy(listPendingDeletion = list) }
    }

    fun dismissDeleteListDialog() {
        _uiState.update { it.copy(listPendingDeletion = null) }
    }

    fun confirmDeleteList() {
        val target = _uiState.value.listPendingDeletion ?: return
        _uiState.update { it.copy(listPendingDeletion = null) }
        viewModelScope.launch {
            val currentDefault = settingsRepository.getDefaultListId().first()
            if (currentDefault == target.id) {
                settingsRepository.setDefaultListId(null)
            }
            listRepository.deleteList(target.id)
            reminderScheduler.reconcileAll()
        }
    }

    fun syncCatalogNow() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isCatalogSyncing = true,
                    catalogSyncProgress = null,
                    catalogSyncStageLabel = "Aggiornamento AIFA..."
                )
            }

            val aifaResult = aifaCatalogRepository.syncCatalog { progress ->
                _uiState.update {
                    it.copy(
                        catalogSyncProgress = progress,
                        catalogSyncStageLabel = "Farmaci AIFA"
                    )
                }
            }

            _uiState.update {
                it.copy(
                    catalogSyncProgress = null,
                    catalogSyncStageLabel = "Dispositivi Medici..."
                )
            }
            val devicesResult = medicalDeviceRepository.syncMedicalDevices { progress ->
                _uiState.update {
                    it.copy(
                        catalogSyncProgress = progress,
                        catalogSyncStageLabel = "Dispositivi Medici"
                    )
                }
            }

            val hasError = aifaResult.isFailure || devicesResult.isFailure
            val errorMsg = aifaResult.exceptionOrNull()?.message ?: devicesResult.exceptionOrNull()?.message

            _uiState.update {
                it.copy(
                    isCatalogSyncing = false,
                    catalogSyncProgress = null,
                    catalogSyncStageLabel = "",
                    isCatalogOutdated = hasError,
                    errorMessage = if (hasError) errorMsg else null
                )
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }
}
