package eu.frigo.farmafacile.presentation.screens.addedit

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.frigo.farmafacile.domain.model.DosageSchedule
import eu.frigo.farmafacile.domain.model.DosageScheduleMode
import eu.frigo.farmafacile.domain.model.IntervalAnchorMode
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.DayOfWeek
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
    val initialOpenedDate: LocalDate? = null,
    val openedDate: LocalDate? = null,
    val paoDays: Int? = null,
    val paoRecalculationEnabled: Boolean = true,
    val defaultPaoDays: Int = SettingsRepository.DEFAULT_PAO_DAYS,
    val showSplitConfirmDialog: Boolean = false,
    val lotNumber: String = "",
    val serialNumber: String = "",
    val quantity: Int = 1,
    val notes: String = "",
    val leafletUrl: String = "",
    val localLeafletPdfPath: String? = null,
    val isManualEntry: Boolean = true,
    val isDosageActive: Boolean = false,
    val dosageMode: DosageScheduleMode = DosageScheduleMode.TIMES_PER_DAY,
    val dosageTimes: List<String> = emptyList(),
    val intervalHours: Int = 8,
    val intervalAnchorMode: IntervalAnchorMode = IntervalAnchorMode.FIXED_SCHEDULE,
    val daysOfWeekMask: Int = DosageSchedule.ALL_DAYS_MASK,
    val dosageEndDate: LocalDate? = null,
    val dosagePersonLabel: String = "",
    val decrementQuantityOnTake: Boolean = false,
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
    private val settingsRepository: SettingsRepository,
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
        loadPaoSettings()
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

    private fun loadPaoSettings() {
        viewModelScope.launch {
            val enabled = settingsRepository.isPaoRecalculationEnabled().first()
            val defaultDays = settingsRepository.getDefaultPaoDays().first()
            _uiState.update {
                it.copy(
                    paoRecalculationEnabled = enabled,
                    defaultPaoDays = defaultDays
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
                        initialOpenedDate = medicine.openedDate,
                        openedDate = medicine.openedDate,
                        paoDays = medicine.paoDays,
                        lotNumber = medicine.lotNumber ?: "",
                        serialNumber = medicine.serialNumber ?: "",
                        quantity = medicine.quantity,
                        notes = medicine.notes ?: "",
                        leafletUrl = medicine.leafletUrl ?: "",
                        localLeafletPdfPath = medicine.localLeafletPdfPath,
                        isManualEntry = medicine.isManualEntry,
                        isDosageActive = medicine.dosageSchedule?.isActive ?: false,
                        dosageMode = medicine.dosageSchedule?.effectiveMode ?: DosageScheduleMode.TIMES_PER_DAY,
                        dosageTimes = medicine.dosageSchedule?.times ?: emptyList(),
                        intervalHours = medicine.dosageSchedule?.intervalHours ?: 8,
                        intervalAnchorMode = medicine.dosageSchedule?.effectiveIntervalAnchorMode
                            ?: IntervalAnchorMode.FIXED_SCHEDULE,
                        daysOfWeekMask = medicine.dosageSchedule?.effectiveDaysOfWeekMask
                            ?: DosageSchedule.ALL_DAYS_MASK,
                        dosageEndDate = medicine.dosageSchedule?.parsedEndDate(),
                        dosagePersonLabel = medicine.dosageSchedule?.personLabel ?: "",
                        decrementQuantityOnTake = medicine.dosageSchedule?.decrementQuantityOnTake ?: false,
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
        _uiState.update {
            it.copy(
                openedDate = LocalDate.now(clock),
                paoDays = it.paoDays ?: if (it.paoRecalculationEnabled) it.defaultPaoDays else null
            )
        }
    }
    fun clearOpenedState() {
        _uiState.update { it.copy(openedDate = null, paoDays = null) }
    }
    fun dismissSplitDialog() {
        _uiState.update { it.copy(showSplitConfirmDialog = false) }
    }
    fun clearAnotherBoxMessage() { _uiState.update { it.copy(anotherBoxSavedMessage = null) } }
    fun onLotChanged(value: String) { _uiState.update { it.copy(lotNumber = value) } }
    fun onSerialChanged(value: String) { _uiState.update { it.copy(serialNumber = value) } }
    fun onQuantityChanged(value: Int) { _uiState.update { it.copy(quantity = value.coerceAtLeast(0)) } }
    fun onNotesChanged(value: String) { _uiState.update { it.copy(notes = value) } }
    fun onLeafletUrlChanged(value: String) { _uiState.update { it.copy(leafletUrl = value) } }
    fun onLocalLeafletPdfAttached(fileName: String) { _uiState.update { it.copy(localLeafletPdfPath = fileName) } }
    fun onLocalLeafletPdfRemoved() { _uiState.update { it.copy(localLeafletPdfPath = null) } }
    fun onLeafletImportError(message: String) { _uiState.update { it.copy(errorMessage = message) } }
    fun onDosageActiveChanged(active: Boolean) { _uiState.update { it.copy(isDosageActive = active) } }
    fun onDosageModeChanged(mode: DosageScheduleMode) { _uiState.update { it.copy(dosageMode = mode) } }
    fun onIntervalHoursChanged(hours: Int) { _uiState.update { it.copy(intervalHours = hours.coerceAtLeast(1)) } }
    fun onIntervalAnchorModeChanged(mode: IntervalAnchorMode) { _uiState.update { it.copy(intervalAnchorMode = mode) } }
    fun toggleDayOfWeek(day: DayOfWeek) {
        val bit = DosageSchedule.dayBit(day)
        _uiState.update { state ->
            val toggled = state.daysOfWeekMask xor bit
            // Prevent unchecking all 7 days
            if (toggled == 0) state else state.copy(daysOfWeekMask = toggled)
        }
    }
    fun onDosageEndDateChanged(date: LocalDate?) { _uiState.update { it.copy(dosageEndDate = date) } }
    fun onDosagePersonLabelChanged(label: String) { _uiState.update { it.copy(dosagePersonLabel = label) } }
    fun onDecrementQuantityOnTakeChanged(enabled: Boolean) { _uiState.update { it.copy(decrementQuantityOnTake = enabled) } }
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
        val state = _uiState.value
        if (state.name.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Il nome del farmaco è obbligatorio") }
            return
        }
        val shouldPromptSplit = state.medicineId != null &&
            state.initialOpenedDate == null &&
            state.openedDate != null &&
            state.quantity > 1
        if (shouldPromptSplit) {
            _uiState.update { it.copy(showSplitConfirmDialog = true) }
            return
        }
        persistMedicine(prepareAnotherBox = false)
    }

    fun confirmOpenAllAndSave() {
        _uiState.update { it.copy(showSplitConfirmDialog = false) }
        persistMedicine(prepareAnotherBox = false)
    }

    fun confirmSplitOpenSingleAndSave() {
        val state = _uiState.value
        _uiState.update { it.copy(showSplitConfirmDialog = false, isSaving = true) }
        viewModelScope.launch {
            val nowMillis = clock.millis()
            val schedule = buildDosageSchedule(state, nowMillis)

            val originalClosed = UserMedicine(
                id = checkNotNull(state.medicineId),
                listId = listId,
                name = state.name.trim(),
                activeIngredient = state.activeIngredient.trim().takeIf { it.isNotBlank() },
                aic = state.aic.trim().takeIf { it.isNotBlank() },
                expiryDate = state.expiryDate,
                openedDate = null,
                paoDays = null,
                lotNumber = state.lotNumber.trim().takeIf { it.isNotBlank() },
                serialNumber = state.serialNumber.trim().takeIf { it.isNotBlank() },
                quantity = (state.quantity - 1).coerceAtLeast(1),
                notes = state.notes.trim().takeIf { it.isNotBlank() },
                leafletUrl = state.leafletUrl.trim().takeIf { it.isNotBlank() },
                localLeafletPdfPath = state.localLeafletPdfPath,
                // Move active dosage schedule to the opened box to avoid duplicate alarms
                dosageSchedule = null,
                isManualEntry = state.isManualEntry,
                isDeleted = false,
                createdAt = state.existingCreatedAt ?: nowMillis,
                updatedAt = nowMillis
            )

            val openedBox = originalClosed.copy(
                id = UUID.randomUUID().toString(),
                openedDate = state.openedDate,
                paoDays = state.paoDays,
                // Keep GS1 AI (21) serial number on the original box to avoid false duplicate warnings
                serialNumber = null,
                quantity = 1,
                dosageSchedule = schedule,
                createdAt = nowMillis,
                updatedAt = nowMillis
            )

            userMedicineRepository.splitAndOpenMedicine(originalClosed, openedBox)
            reminderScheduler.syncMedicineReminders(originalClosed.id)
            reminderScheduler.syncMedicineReminders(openedBox.id)

            _uiState.update { it.copy(isSaving = false, saveSuccess = true) }
        }
    }

    fun saveAndAddAnotherBox() {
        persistMedicine(prepareAnotherBox = true)
    }

    private fun buildDosageSchedule(state: AddEditUiState, nowMillis: Long): DosageSchedule? {
        val hasValidDosage = state.isDosageActive && (
            (state.dosageMode == DosageScheduleMode.TIMES_PER_DAY && state.dosageTimes.isNotEmpty()) ||
                (state.dosageMode == DosageScheduleMode.EVERY_N_HOURS && state.intervalHours > 0)
            )
        return if (hasValidDosage) {
            DosageSchedule(
                times = if (state.dosageMode == DosageScheduleMode.TIMES_PER_DAY) state.dosageTimes else emptyList(),
                instructions = state.dosageInstructions.takeIf { it.isNotBlank() },
                isActive = true,
                mode = state.dosageMode,
                intervalHours = if (state.dosageMode == DosageScheduleMode.EVERY_N_HOURS) state.intervalHours else null,
                intervalAnchorMode = state.intervalAnchorMode,
                anchorStartEpochMillis = if (state.dosageMode == DosageScheduleMode.EVERY_N_HOURS) nowMillis else null,
                daysOfWeekMask = state.daysOfWeekMask,
                endDateIso = state.dosageEndDate?.toString(),
                decrementQuantityOnTake = state.decrementQuantityOnTake,
                personLabel = state.dosagePersonLabel.trim().takeIf { it.isNotBlank() }
            )
        } else null
    }

    private fun persistMedicine(prepareAnotherBox: Boolean) {
        val state = _uiState.value
        if (state.name.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Il nome del farmaco è obbligatorio") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }

            val nowMillis = clock.millis()
            val schedule = buildDosageSchedule(state, nowMillis)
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
                localLeafletPdfPath = state.localLeafletPdfPath,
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
