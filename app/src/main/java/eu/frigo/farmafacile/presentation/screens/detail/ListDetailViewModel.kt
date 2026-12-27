package eu.frigo.farmafacile.presentation.screens.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.frigo.farmafacile.core.utils.EffectiveExpiryCalculator
import eu.frigo.farmafacile.core.utils.EffectiveExpiryResult
import eu.frigo.farmafacile.core.utils.ExpiryStatus
import eu.frigo.farmafacile.core.utils.ExpiryUrgencyLevel
import eu.frigo.farmafacile.domain.model.MedicineList
import eu.frigo.farmafacile.domain.model.SyncProgress
import eu.frigo.farmafacile.domain.model.UserMedicine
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
import kotlinx.coroutines.launch
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject

enum class FilterUrgency {
    ALL,
    CRITICAL_AND_EXPIRED,
    OPENED_PAO,
    WARNING_30_90,
    GOOD_OVER_90
}

sealed class LeafletResolution {
    data class LocalPdf(val fileName: String) : LeafletResolution()
    data class DirectHttps(val url: String) : LeafletResolution()
    data class AifaPortal(val url: String, val aicToCopy: String) : LeafletResolution()
    data class ExternalSearchConfirmation(val url: String, val medicineName: String) : LeafletResolution()
}

data class MedicineItemUi(
    val medicine: UserMedicine,
    val expiryStatus: ExpiryStatus,
    val effectiveExpiry: EffectiveExpiryResult = EffectiveExpiryCalculator.calculate(
        medicine.expiryDate,
        medicine.openedDate,
        medicine.paoDays
    )
)

data class ListDetailUiState(
    val list: MedicineList? = null,
    val medicines: List<MedicineItemUi> = emptyList(),
    val filteredMedicines: List<MedicineItemUi> = emptyList(),
    val searchQuery: String = "",
    val activeFilter: FilterUrgency = FilterUrgency.ALL,
    val isLoading: Boolean = false,
    val isCatalogNeverDownloaded: Boolean = false,
    val isCatalogBannerDismissed: Boolean = false,
    val isCatalogOutdated: Boolean = false,
    val isCatalogSyncing: Boolean = false,
    val catalogSyncProgress: SyncProgress? = null,
    val catalogSyncStageLabel: String = "",
    val paoRecalculationEnabled: Boolean = true,
    val defaultPaoDays: Int = SettingsRepository.DEFAULT_PAO_DAYS,
    val pendingOpenMedicine: UserMedicine? = null,
    val recentlyDeletedMedicine: UserMedicine? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class ListDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val listRepository: MedicineListRepository,
    private val userMedicineRepository: UserMedicineRepository,
    private val aifaCatalogRepository: AifaCatalogRepository,
    private val medicalDeviceRepository: MedicalDeviceRepository,
    private val settingsRepository: SettingsRepository,
    private val reminderScheduler: ReminderScheduler,
    private val clock: Clock
) : ViewModel() {

    val listId: String = checkNotNull(savedStateHandle["listId"])

    private val _currentList = MutableStateFlow<MedicineList?>(null)
    private val _searchQuery = MutableStateFlow("")
    private val _activeFilter = MutableStateFlow(FilterUrgency.ALL)
    private val _pendingOpenMedicine = MutableStateFlow<UserMedicine?>(null)
    private val _recentlyDeletedMedicine = MutableStateFlow<UserMedicine?>(null)
    private val _errorMessage = MutableStateFlow<String?>(null)
    private val _isCatalogSyncing = MutableStateFlow(false)
    private val _catalogSyncProgress = MutableStateFlow<SyncProgress?>(null)
    private val _catalogSyncStageLabel = MutableStateFlow("")

    val uiState: StateFlow<ListDetailUiState> = combine(
        _currentList,
        userMedicineRepository.getMedicinesByList(listId),
        _searchQuery,
        _activeFilter,
        _recentlyDeletedMedicine,
        _errorMessage,
        settingsRepository.isPaoRecalculationEnabled(),
        settingsRepository.getDefaultPaoDays(),
        _pendingOpenMedicine,
        aifaCatalogRepository.getCatalogLastUpdatedTimestamp(),
        medicalDeviceRepository.getDevicesLastUpdatedTimestamp(),
        settingsRepository.isCatalogBannerDismissed(),
        _isCatalogSyncing,
        _catalogSyncProgress,
        _catalogSyncStageLabel
    ) { params ->
        val currentList = params[0] as? MedicineList
        @Suppress("UNCHECKED_CAST")
        val medicines = params[1] as List<UserMedicine>
        val query = params[2] as String
        val filter = params[3] as FilterUrgency
        val recentlyDeleted = params[4] as? UserMedicine
        val error = params[5] as? String
        val paoEnabled = params[6] as Boolean
        val defaultPaoDays = params[7] as Int
        val pendingOpen = params[8] as? UserMedicine
        val aifaLastUpdated = params[9] as? Long
        val devicesLastUpdated = params[10] as? Long
        val bannerDismissed = params[11] as Boolean
        val isSyncing = params[12] as Boolean
        val syncProgress = params[13] as? SyncProgress
        val syncStageLabel = params[14] as String
        val today = LocalDate.now(clock)

        val neverDownloaded = aifaLastUpdated == null && devicesLastUpdated == null
        val outdatedThresholdMs = 100L * 24 * 60 * 60 * 1000
        val nowMillis = clock.millis()
        val aifaOutdated = aifaLastUpdated != null && (nowMillis - aifaLastUpdated > outdatedThresholdMs)
        val devicesOutdated = devicesLastUpdated != null && (nowMillis - devicesLastUpdated > outdatedThresholdMs)

        val items = medicines.map { med ->
            val effective = EffectiveExpiryCalculator.calculate(
                packageExpiryDate = med.expiryDate,
                openedDate = med.openedDate,
                paoDays = med.paoDays,
                referenceDate = today,
                recalculateOnOpen = paoEnabled
            )
            MedicineItemUi(
                medicine = med,
                expiryStatus = effective.status,
                effectiveExpiry = effective
            )
        }

        val filtered = items.filter { item ->
            val matchesQuery = query.isBlank() ||
                item.medicine.name.contains(query, ignoreCase = true) ||
                (item.medicine.activeIngredient?.contains(query, ignoreCase = true) == true) ||
                (item.medicine.aic?.contains(query) == true)

            val matchesFilter = when (filter) {
                FilterUrgency.ALL -> true
                FilterUrgency.CRITICAL_AND_EXPIRED ->
                    item.expiryStatus.level == ExpiryUrgencyLevel.EXPIRED ||
                        item.expiryStatus.level == ExpiryUrgencyLevel.CRITICAL
                FilterUrgency.OPENED_PAO -> item.medicine.openedDate != null
                FilterUrgency.WARNING_30_90 -> item.expiryStatus.level == ExpiryUrgencyLevel.WARNING
                FilterUrgency.GOOD_OVER_90 -> item.expiryStatus.level == ExpiryUrgencyLevel.GOOD
            }

            matchesQuery && matchesFilter
        }

        ListDetailUiState(
            list = currentList,
            medicines = items,
            filteredMedicines = filtered,
            searchQuery = query,
            activeFilter = filter,
            isCatalogNeverDownloaded = neverDownloaded,
            isCatalogBannerDismissed = bannerDismissed,
            isCatalogOutdated = aifaOutdated || devicesOutdated,
            isCatalogSyncing = isSyncing,
            catalogSyncProgress = syncProgress,
            catalogSyncStageLabel = syncStageLabel,
            paoRecalculationEnabled = paoEnabled,
            defaultPaoDays = defaultPaoDays,
            pendingOpenMedicine = pendingOpen,
            recentlyDeletedMedicine = recentlyDeleted,
            errorMessage = error
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ListDetailUiState())

    init {
        loadListDetails()
    }

    fun dismissCatalogBanner() {
        viewModelScope.launch {
            settingsRepository.setCatalogBannerDismissed(true)
        }
    }

    fun syncCatalogNow() {
        if (_isCatalogSyncing.value) return
        viewModelScope.launch {
            _isCatalogSyncing.value = true
            _catalogSyncProgress.value = null
            _catalogSyncStageLabel.value = "Aggiornamento AIFA..."

            val aifaResult = aifaCatalogRepository.syncCatalog { progress ->
                _catalogSyncProgress.value = progress
                _catalogSyncStageLabel.value = "Farmaci AIFA"
            }

            _catalogSyncProgress.value = null
            _catalogSyncStageLabel.value = "Dispositivi Medici..."
            val devicesResult = medicalDeviceRepository.syncMedicalDevices { progress ->
                _catalogSyncProgress.value = progress
                _catalogSyncStageLabel.value = "Dispositivi Medici"
            }

            val hasError = aifaResult.isFailure || devicesResult.isFailure
            val errorMsg = aifaResult.exceptionOrNull()?.message ?: devicesResult.exceptionOrNull()?.message

            _isCatalogSyncing.value = false
            _catalogSyncProgress.value = null
            _catalogSyncStageLabel.value = ""
            if (hasError) {
                _errorMessage.value = errorMsg
            }
        }
    }

    private fun loadListDetails() {
        viewModelScope.launch {
            _currentList.value = listRepository.getListById(listId)
        }
    }

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun onFilterSelected(filter: FilterUrgency) {
        _activeFilter.value = filter
    }

    fun deleteMedicine(medicine: UserMedicine) {
        viewModelScope.launch {
            userMedicineRepository.softDeleteMedicine(medicine.id)
            reminderScheduler.cancelMedicineReminders(medicine.id)
            _recentlyDeletedMedicine.value = medicine
        }
    }

    fun undoDeleteMedicine() {
        val deleted = _recentlyDeletedMedicine.value ?: return
        _recentlyDeletedMedicine.value = null
        viewModelScope.launch {
            userMedicineRepository.restoreMedicine(deleted.id)
            reminderScheduler.syncMedicineReminders(deleted.id)
        }
    }

    fun clearRecentlyDeleted() {
        _recentlyDeletedMedicine.value = null
    }

    fun markOpenedToday(medicine: UserMedicine) {
        if (medicine.quantity > 1) {
            _pendingOpenMedicine.value = medicine
        } else {
            markAllOpenedToday(medicine)
        }
    }

    fun dismissOpenDialog() {
        _pendingOpenMedicine.value = null
    }

    fun openSingleBoxToday(medicine: UserMedicine) {
        _pendingOpenMedicine.value = null
        if (medicine.quantity <= 1) {
            markAllOpenedToday(medicine)
            return
        }
        viewModelScope.launch {
            val paoEnabled = settingsRepository.isPaoRecalculationEnabled().first()
            val defaultPaoDays = settingsRepository.getDefaultPaoDays().first()
            val nowMillis = clock.millis()
            val today = LocalDate.now(clock)

            val originalClosed = medicine.copy(
                quantity = medicine.quantity - 1,
                openedDate = null,
                paoDays = null,
                // Move active dosage schedule to the opened box to avoid duplicate alarms
                dosageSchedule = null,
                updatedAt = nowMillis
            )
            val openedBox = medicine.copy(
                id = UUID.randomUUID().toString(),
                quantity = 1,
                openedDate = today,
                paoDays = if (paoEnabled) (medicine.paoDays ?: defaultPaoDays) else medicine.paoDays,
                // Keep GS1 AI (21) serial number on the original box to avoid false duplicate warnings
                serialNumber = null,
                createdAt = nowMillis,
                updatedAt = nowMillis
            )
            userMedicineRepository.splitAndOpenMedicine(originalClosed, openedBox)
            reminderScheduler.syncMedicineReminders(originalClosed.id)
            reminderScheduler.syncMedicineReminders(openedBox.id)
        }
    }

    fun markAllOpenedToday(medicine: UserMedicine) {
        _pendingOpenMedicine.value = null
        viewModelScope.launch {
            val paoEnabled = settingsRepository.isPaoRecalculationEnabled().first()
            val defaultPaoDays = settingsRepository.getDefaultPaoDays().first()
            userMedicineRepository.insertOrUpdateMedicine(
                medicine.copy(
                    openedDate = LocalDate.now(clock),
                    paoDays = if (paoEnabled) (medicine.paoDays ?: defaultPaoDays) else medicine.paoDays,
                    updatedAt = clock.millis()
                )
            )
            reminderScheduler.syncMedicineReminders(medicine.id)
        }
    }

    fun updateQuantity(medicine: UserMedicine, delta: Int) {
        val newQty = (medicine.quantity + delta).coerceAtLeast(0)
        if (newQty == medicine.quantity) return
        viewModelScope.launch {
            userMedicineRepository.insertOrUpdateMedicine(
                medicine.copy(
                    quantity = newQty,
                    updatedAt = clock.millis()
                )
            )
            reminderScheduler.syncMedicineReminders(medicine.id)
        }
    }

    /**
     * Resolves a safe leaflet (bugiardino) target with strict privacy & security priority:
     * 1. Offline local PDF attached by the user (opened via FileProvider).
     * 2. Direct URL only if it is a valid `https://` URI with a non-blank host.
     * 3. Official AIFA medicine portal if an AIC code is available (copies AIC for 1-tap search).
     * 4. URL-encoded external search requiring explicit user confirmation (health data privacy).
     */
    fun resolveLeaflet(medicine: UserMedicine): LeafletResolution {
        val localPdf = medicine.localLeafletPdfPath?.trim()
        if (!localPdf.isNullOrBlank()) {
            return LeafletResolution.LocalPdf(localPdf)
        }
        val directUrl = medicine.leafletUrl?.trim()
        if (!directUrl.isNullOrBlank() && isValidHttpsUrl(directUrl)) {
            return LeafletResolution.DirectHttps(directUrl)
        }
        val aic = medicine.aic?.trim()
        if (!aic.isNullOrBlank()) {
            return LeafletResolution.AifaPortal(
                url = "https://medicinali.aifa.gov.it/",
                aicToCopy = aic
            )
        }
        val encodedQuery = URLEncoder.encode(
            "${medicine.name} foglio illustrativo",
            StandardCharsets.UTF_8.name()
        )
        return LeafletResolution.ExternalSearchConfirmation(
            url = "https://www.google.com/search?q=$encodedQuery",
            medicineName = medicine.name
        )
    }

    fun clearError() {
        _errorMessage.value = null
    }

    companion object {
        fun isValidHttpsUrl(rawUrl: String): Boolean {
            return runCatching {
                val uri = URI(rawUrl)
                uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
            }.getOrDefault(false)
        }
    }
}
