package eu.frigo.farmafacile.presentation.screens.addedit

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.frigo.farmafacile.domain.model.DosageSchedule
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject

data class AddEditUiState(
    val medicineId: String? = null,
    val existingCreatedAt: Long? = null,
    val name: String = "",
    val activeIngredient: String = "",
    val aic: String = "",
    val expiryDate: LocalDate? = null,
    val openedDate: LocalDate? = null,
    val paoDays: Int? = null,
    val lotNumber: String = "",
    val serialNumber: String = "",
    val quantity: Int = 1,
    val notes: String = "",
    val leafletUrl: String = "",
    val isManualEntry: Boolean = true,
    val isDosageActive: Boolean = false,
    val dosageTimes: List<String> = emptyList(),
    val dosageInstructions: String = "",
    val isSaving: Boolean = false,
    val saveSuccess: Boolean = false,
    val anotherBoxSavedMessage: String? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class AddEditMedicineViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val userMedicineRepository: UserMedicineRepository,
    private val reminderScheduler: ReminderScheduler,
    private val clock: Clock
) : ViewModel() {

    val listId: String = checkNotNull(savedStateHandle["listId"])
    private val existingMedId: String? = savedStateHandle["medicineId"]
    private val initialAic: String? = savedStateHandle["aic"]
    private val initialExpiry: String? = savedStateHandle["expiry"]
    private val initialLot: String? = savedStateHandle["lot"]
    private val initialSerial: String? = savedStateHandle["serial"]

    private val _uiState = MutableStateFlow(AddEditUiState())
    val uiState: StateFlow<AddEditUiState> = _uiState.asStateFlow()

    init {
        if (!existingMedId.isNullOrBlank()) {
            loadExistingMedicine(existingMedId)
        } else {
            _uiState.update {
                it.copy(
                    aic = initialAic ?: "",
                    expiryDate = initialExpiry?.let { raw -> runCatching { LocalDate.parse(raw) }.getOrNull() },
                    lotNumber = initialLot ?: "",
                    serialNumber = initialSerial ?: ""
                )
            }
        }
    }

    private fun loadExistingMedicine(id: String) {
        viewModelScope.launch {
            val medicine = userMedicineRepository.getMedicineById(id)
            if (medicine != null) {
                _uiState.update {
                    it.copy(
                        medicineId = medicine.id,
                        existingCreatedAt = medicine.createdAt,
                        name = medicine.name,
                        activeIngredient = medicine.activeIngredient ?: "",
                        aic = medicine.aic ?: "",
                        expiryDate = medicine.expiryDate,
                        openedDate = medicine.openedDate,
                        paoDays = medicine.paoDays,
                        lotNumber = medicine.lotNumber ?: "",
                        serialNumber = medicine.serialNumber ?: "",
                        quantity = medicine.quantity,
                        notes = medicine.notes ?: "",
                        leafletUrl = medicine.leafletUrl ?: "",
                        isManualEntry = medicine.isManualEntry,
                        isDosageActive = medicine.dosageSchedule?.isActive ?: false,
                        dosageTimes = medicine.dosageSchedule?.times ?: emptyList(),
                        dosageInstructions = medicine.dosageSchedule?.instructions ?: ""
                    )
                }
            }
        }
    }

    fun onNameChanged(value: String) { _uiState.update { it.copy(name = value) } }
    fun onActiveIngredientChanged(value: String) { _uiState.update { it.copy(activeIngredient = value) } }
    fun onAicChanged(value: String) { _uiState.update { it.copy(aic = value) } }
    fun onExpiryDateChanged(date: LocalDate?) { _uiState.update { it.copy(expiryDate = date) } }
    fun onOpenedDateChanged(date: LocalDate?) { _uiState.update { it.copy(openedDate = date) } }
    fun onPaoDaysChanged(days: Int?) { _uiState.update { it.copy(paoDays = days?.takeIf { d -> d > 0 }) } }
    fun markOpenedToday() {
        _uiState.update { it.copy(openedDate = LocalDate.now(clock), paoDays = it.paoDays ?: 30) }
    }
    fun clearOpenedState() {
        _uiState.update { it.copy(openedDate = null, paoDays = null) }
    }
    fun clearAnotherBoxMessage() { _uiState.update { it.copy(anotherBoxSavedMessage = null) } }
    fun onLotChanged(value: String) { _uiState.update { it.copy(lotNumber = value) } }
    fun onSerialChanged(value: String) { _uiState.update { it.copy(serialNumber = value) } }
    fun onQuantityChanged(value: Int) { _uiState.update { it.copy(quantity = value.coerceAtLeast(0)) } }
    fun onNotesChanged(value: String) { _uiState.update { it.copy(notes = value) } }
    fun onLeafletUrlChanged(value: String) { _uiState.update { it.copy(leafletUrl = value) } }
    fun onDosageActiveChanged(active: Boolean) { _uiState.update { it.copy(isDosageActive = active) } }
    fun onDosageInstructionsChanged(inst: String) { _uiState.update { it.copy(dosageInstructions = inst) } }

    fun addDosageTime(time: String) {
        _uiState.update { state ->
            if (time in state.dosageTimes) state
            else state.copy(dosageTimes = (state.dosageTimes + time).sorted())
        }
    }

    fun removeDosageTime(time: String) {
        _uiState.update { state ->
            state.copy(dosageTimes = state.dosageTimes - time)
        }
    }

    fun save() {
        persistMedicine(prepareAnotherBox = false)
    }

    fun saveAndAddAnotherBox() {
        persistMedicine(prepareAnotherBox = true)
    }

    private fun persistMedicine(prepareAnotherBox: Boolean) {
        val state = _uiState.value
        if (state.name.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Il nome del farmaco è obbligatorio") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }

            val schedule = if (state.isDosageActive && state.dosageTimes.isNotEmpty()) {
                DosageSchedule(
                    times = state.dosageTimes,
                    instructions = state.dosageInstructions.takeIf { it.isNotBlank() },
                    isActive = true
                )
            } else null

            val nowMillis = clock.millis()
            val medicine = UserMedicine(
                id = state.medicineId ?: UUID.randomUUID().toString(),
                listId = listId,
                name = state.name.trim(),
                activeIngredient = state.activeIngredient.trim().takeIf { it.isNotBlank() },
                aic = state.aic.trim().takeIf { it.isNotBlank() },
                expiryDate = state.expiryDate,
                openedDate = state.openedDate,
                paoDays = state.paoDays,
                lotNumber = state.lotNumber.trim().takeIf { it.isNotBlank() },
                serialNumber = state.serialNumber.trim().takeIf { it.isNotBlank() },
                quantity = state.quantity,
                notes = state.notes.trim().takeIf { it.isNotBlank() },
                leafletUrl = state.leafletUrl.trim().takeIf { it.isNotBlank() },
                dosageSchedule = schedule,
                isManualEntry = state.isManualEntry,
                isDeleted = false,
                createdAt = state.existingCreatedAt ?: nowMillis,
                updatedAt = nowMillis
            )

            userMedicineRepository.insertOrUpdateMedicine(medicine)
            reminderScheduler.syncMedicineReminders(medicine.id)

            if (prepareAnotherBox) {
                _uiState.update {
                    it.copy(
                        medicineId = null,
                        existingCreatedAt = null,
                        expiryDate = null,
                        openedDate = null,
                        lotNumber = "",
                        serialNumber = "",
                        quantity = 1,
                        isSaving = false,
                        saveSuccess = false,
                        anotherBoxSavedMessage = "Confezione salvata! Inserisci scadenza e lotto della nuova confezione."
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        saveSuccess = true
                    )
                }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }
}
