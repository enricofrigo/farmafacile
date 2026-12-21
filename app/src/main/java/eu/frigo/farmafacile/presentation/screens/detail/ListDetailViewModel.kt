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
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.MedicineListRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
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
    val recentlyDeletedMedicine: UserMedicine? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class ListDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val listRepository: MedicineListRepository,
    private val userMedicineRepository: UserMedicineRepository,
    private val reminderScheduler: ReminderScheduler
) : ViewModel() {

    val listId: String = checkNotNull(savedStateHandle["listId"])

    private val _currentList = MutableStateFlow<MedicineList?>(null)
    private val _searchQuery = MutableStateFlow("")
    private val _activeFilter = MutableStateFlow(FilterUrgency.ALL)
    private val _recentlyDeletedMedicine = MutableStateFlow<UserMedicine?>(null)
    private val _errorMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ListDetailUiState> = combine(
        _currentList,
        userMedicineRepository.getMedicinesByList(listId),
        _searchQuery,
        _activeFilter,
        _recentlyDeletedMedicine,
        _errorMessage
    ) { params ->
        val currentList = params[0] as? MedicineList
        @Suppress("UNCHECKED_CAST")
        val medicines = params[1] as List<UserMedicine>
        val query = params[2] as String
        val filter = params[3] as FilterUrgency
        val recentlyDeleted = params[4] as? UserMedicine
        val error = params[5] as? String

        val items = medicines.map { med ->
            val effective = EffectiveExpiryCalculator.calculate(
                packageExpiryDate = med.expiryDate,
                openedDate = med.openedDate,
                paoDays = med.paoDays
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
            recentlyDeletedMedicine = recentlyDeleted,
            errorMessage = error
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ListDetailUiState())

    init {
        loadListDetails()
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

    fun markOpenedToday(medicine: UserMedicine, defaultPaoDays: Int = 30) {
        viewModelScope.launch {
            userMedicineRepository.insertOrUpdateMedicine(
                medicine.copy(
                    openedDate = LocalDate.now(),
                    paoDays = medicine.paoDays ?: defaultPaoDays,
                    updatedAt = System.currentTimeMillis()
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
                    updatedAt = System.currentTimeMillis()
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
