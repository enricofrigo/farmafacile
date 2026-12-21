package eu.frigo.farmafacile.presentation.screens.scanner

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.frigo.farmafacile.core.barcode.ClassifiedBarcode
import eu.frigo.farmafacile.core.barcode.PharmaBarcodeClassifier
import eu.frigo.farmafacile.core.gs1.Gs1BarcodeData
import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.model.MedicalDevice
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

data class ScannerUiState(
    val isScanning: Boolean = true,
    val scannedBarcodeData: Gs1BarcodeData? = null,
    val isCode32Scan: Boolean = false,
    val duplicateSerialMedicineName: String? = null,
    val matchedAifaMedicine: AifaMedicine? = null,
    val matchedMedicalDevice: MedicalDevice? = null,
    val showResultDialog: Boolean = false,
    val manualName: String = "",
    val manualActiveIngredient: String = "",
    val manualExpiryDate: LocalDate? = null,
    val manualQuantity: Int = 1,
    val manualNotes: String = "",
    val isSaving: Boolean = false,
    val saveSuccess: Boolean = false,
    val errorMessage: String? = null
)

@HiltViewModel
class ScannerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    val barcodeAnalyzerFactory: BarcodeFrameAnalyzerFactory,
    private val barcodeClassifier: PharmaBarcodeClassifier,
    private val aifaCatalogRepository: AifaCatalogRepository,
    private val medicalDeviceRepository: MedicalDeviceRepository,
    private val userMedicineRepository: UserMedicineRepository,
    private val reminderScheduler: ReminderScheduler
) : ViewModel() {

    val listId: String = checkNotNull(savedStateHandle["listId"])

    private val isScanningGate = AtomicBoolean(true)
    private val _uiState = MutableStateFlow(ScannerUiState())
    val uiState: StateFlow<ScannerUiState> = _uiState.asStateFlow()

    fun onBarcodeScanned(rawValue: String) {
        // Atomic check-and-set prevents concurrent camera frames from opening duplicate dialogs
        if (!isScanningGate.compareAndSet(true, false)) return

        val classified = barcodeClassifier.classify(rawValue)
        if (classified is ClassifiedBarcode.IgnoredOpticalStampSerial) {
            // Silently ignore the optical stamp's secondary numeric serial barcode and keep scanning
            isScanningGate.set(true)
            return
        }

        val (parsedData, isCode32) = when (classified) {
            is ClassifiedBarcode.Gs1DataMatrix -> classified.data to false
            is ClassifiedBarcode.ItalianCode32Aic -> Gs1BarcodeData(
                rawContent = rawValue,
                aic = classified.aic
            ) to true
            is ClassifiedBarcode.EanOrMinsan -> {
                val isNineDigitAic = classified.code.length == 9
                Gs1BarcodeData(
                    rawContent = rawValue,
                    aic = if (isNineDigitAic) classified.code else null,
                    gtin = if (!isNineDigitAic) classified.code else null
                ) to false
            }
            is ClassifiedBarcode.Unknown -> Gs1BarcodeData(rawContent = rawValue) to false
            is ClassifiedBarcode.IgnoredOpticalStampSerial -> return
        }

        _uiState.update {
            it.copy(
                isScanning = false,
                scannedBarcodeData = parsedData,
                isCode32Scan = isCode32,
                manualExpiryDate = parsedData.expirationDate,
                duplicateSerialMedicineName = null
            )
        }

        viewModelScope.launch {
            val aic = parsedData.aic
            val manufacturerCode = parsedData.manufacturerCode
            val gtin = parsedData.gtin
            val serialNumber = parsedData.serialNumber

            // Check for duplicate box by GS1 AI (21) serial number
            val duplicateName = serialNumber?.takeIf { it.isNotBlank() }?.let { sn ->
                userMedicineRepository.findActiveBySerialNumber(listId, sn)?.name
            }

            // 1. Search AIFA medicines by AIC (AI 716 / Code 32) if present, or fallback via Italian GTIN
            var aifaMatch: AifaMedicine? = null
            if (aic != null) {
                aifaMatch = aifaCatalogRepository.getMedicineByAic(aic)
            }
            if (aifaMatch == null && !gtin.isNullOrBlank()) {
                for (candidateAic in Gs1DataMatrixParser.extractItalianAicCandidatesFromGtin(gtin)) {
                    aifaMatch = aifaCatalogRepository.getMedicineByAic(candidateAic)
                    if (aifaMatch != null) break
                }
            }

            if (aifaMatch != null) {
                _uiState.update {
                    it.copy(
                        matchedAifaMedicine = aifaMatch,
                        matchedMedicalDevice = null,
                        duplicateSerialMedicineName = duplicateName,
                        manualName = aifaMatch.denominazione,
                        manualActiveIngredient = aifaMatch.principioAttivo ?: "",
                        showResultDialog = true
                    )
                }
                return@launch
            }

            // 2. Search Medical Devices catalog strictly by REF/Catalog Code, GTIN, or RDM (never by lot/serial)
            var deviceMatch: MedicalDevice? = null

            if (!manufacturerCode.isNullOrBlank()) {
                deviceMatch = medicalDeviceRepository.findDeviceByCodeOrGtin(manufacturerCode)
            }

            if (deviceMatch == null && !gtin.isNullOrBlank()) {
                deviceMatch = medicalDeviceRepository.findDeviceByCodeOrGtin(gtin)
                if (deviceMatch == null && gtin.startsWith("0")) {
                    deviceMatch = medicalDeviceRepository.findDeviceByCodeOrGtin(gtin.drop(1))
                }
            }

            if (deviceMatch == null && !aic.isNullOrBlank()) {
                val rdmCandidate = aic.trimStart('0')
                if (rdmCandidate.isNotBlank()) {
                    deviceMatch = medicalDeviceRepository.getDeviceByRdmId(rdmCandidate)
                }
                if (deviceMatch == null) {
                    deviceMatch = medicalDeviceRepository.findDeviceByCodeOrGtin(aic)
                }
            }

            if (deviceMatch == null && classified is ClassifiedBarcode.Unknown && rawValue.isNotBlank()) {
                deviceMatch = medicalDeviceRepository.findDeviceByCodeOrGtin(rawValue.trim())
            }

            if (deviceMatch != null) {
                val cndText = listOfNotNull(
                    deviceMatch.fabbricante,
                    deviceMatch.classificazioneCnd?.let { "CND: $it" }
                ).joinToString(" • ")

                val notesText = listOfNotNull(
                    deviceMatch.codiceCatalogo?.let { "Cod. Fabbricante: $it" },
                    "RDM: ${deviceMatch.rdmId}"
                ).joinToString(" | ")

                _uiState.update {
                    it.copy(
                        matchedAifaMedicine = null,
                        matchedMedicalDevice = deviceMatch,
                        duplicateSerialMedicineName = duplicateName,
                        manualName = deviceMatch.denominazioneCommerciale,
                        manualActiveIngredient = cndText,
                        manualNotes = notesText,
                        showResultDialog = true
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        matchedAifaMedicine = null,
                        matchedMedicalDevice = null,
                        duplicateSerialMedicineName = duplicateName,
                        showResultDialog = true
                    )
                }
            }
        }
    }

    fun onManualNameChanged(name: String) {
        _uiState.update { it.copy(manualName = name) }
    }

    fun onManualActiveIngredientChanged(ai: String) {
        _uiState.update { it.copy(manualActiveIngredient = ai) }
    }

    fun onManualExpiryDateChanged(date: LocalDate?) {
        _uiState.update { it.copy(manualExpiryDate = date) }
    }

    fun onQuantityChanged(qty: Int) {
        _uiState.update { it.copy(manualQuantity = qty.coerceAtLeast(1)) }
    }

    fun onNotesChanged(notes: String) {
        _uiState.update { it.copy(manualNotes = notes) }
    }

    fun onCameraError(message: String) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun resumeScanning() {
        isScanningGate.set(true)
        _uiState.update {
            it.copy(
                isScanning = true,
                scannedBarcodeData = null,
                isCode32Scan = false,
                duplicateSerialMedicineName = null,
                matchedAifaMedicine = null,
                matchedMedicalDevice = null,
                showResultDialog = false,
                manualName = "",
                manualActiveIngredient = "",
                manualExpiryDate = null,
                manualNotes = "",
                manualQuantity = 1,
                errorMessage = null
            )
        }
    }

    fun saveMedicine() {
        val state = _uiState.value
        val parsed = state.scannedBarcodeData ?: return
        val aifa = state.matchedAifaMedicine
        val device = state.matchedMedicalDevice

        val finalName = when {
            aifa != null -> aifa.denominazione
            device != null -> device.denominazioneCommerciale
            else -> state.manualName.trim()
        }

        if (finalName.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Inserisci il nome del farmaco o dispositivo") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }

            val activeIngredient = when {
                aifa != null -> aifa.principioAttivo
                device != null -> listOfNotNull(device.fabbricante, device.classificazioneCnd).joinToString(" - ")
                else -> state.manualActiveIngredient.takeIf { it.isNotBlank() }
            }

            val notes = state.manualNotes.takeIf { it.isNotBlank() }
            val nowMillis = System.currentTimeMillis()

            val medicine = UserMedicine(
                id = UUID.randomUUID().toString(),
                listId = listId,
                name = finalName,
                activeIngredient = activeIngredient,
                aic = parsed.aic ?: device?.rdmId ?: parsed.manufacturerCode,
                expiryDate = parsed.expirationDate ?: state.manualExpiryDate,
                lotNumber = parsed.lotNumber,
                serialNumber = parsed.serialNumber,
                quantity = state.manualQuantity,
                notes = notes,
                leafletUrl = aifa?.linkBugiardino,
                isManualEntry = (aifa == null && device == null),
                isDeleted = false,
                createdAt = nowMillis,
                updatedAt = nowMillis
            )

            userMedicineRepository.insertOrUpdateMedicine(medicine)
            reminderScheduler.syncMedicineReminders(medicine.id)
            _uiState.update {
                it.copy(
                    isSaving = false,
                    saveSuccess = true,
                    showResultDialog = false
                )
            }
        }
    }
}
