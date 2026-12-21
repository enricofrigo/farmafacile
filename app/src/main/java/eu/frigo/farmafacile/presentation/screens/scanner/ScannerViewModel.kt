package eu.frigo.farmafacile.presentation.screens.scanner

import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.frigo.farmafacile.core.barcode.ClassifiedBarcode
import eu.frigo.farmafacile.core.barcode.PharmaBarcodeClassifier
import eu.frigo.farmafacile.core.gs1.Gs1BarcodeData
import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.core.scanner.ImageBarcodeDecoder
import eu.frigo.farmafacile.di.IoDispatcher
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.model.MedicalDevice
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

data class ScannerUiState(
    val isScanning: Boolean = true,
    val isProcessingPhoto: Boolean = false,
    val isWaitingForExpiryScan: Boolean = false,
    val scannedBarcodeData: Gs1BarcodeData? = null,
    val isCode32Scan: Boolean = false,
    val duplicateSerialMedicineName: String? = null,
    val matchedAifaMedicine: AifaMedicine? = null,
    val matchedMedicalDevice: MedicalDevice? = null,
    val aifaSuggestions: List<AifaMedicine> = emptyList(),
    val deviceSuggestions: List<MedicalDevice> = emptyList(),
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
    private val imageBarcodeDecoder: ImageBarcodeDecoder,
    private val barcodeClassifier: PharmaBarcodeClassifier,
    private val aifaCatalogRepository: AifaCatalogRepository,
    private val medicalDeviceRepository: MedicalDeviceRepository,
    private val userMedicineRepository: UserMedicineRepository,
    private val reminderScheduler: ReminderScheduler,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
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

        val (parsedData, isCode32) = toGs1AndFlag(classified, rawValue)
        if (_uiState.value.isWaitingForExpiryScan) {
            mergeExpiryScanAndReturn(parsedData)
            return
        }
        lookupAndShowResult(
            parsedData = parsedData,
            isCode32 = isCode32,
            rawFallback = if (classified is ClassifiedBarcode.Unknown) rawValue else null
        )
    }

    /**
     * Decodes all barcodes present in a user-selected photo [bitmap] and merges complementary
     * codes (e.g., GS1 DataMatrix with GTIN/expiry/lot + Italian Code 32 with AIC/MINSAN).
     */
    fun onPhotoSelected(bitmap: Bitmap) {
        isScanningGate.set(false)
        _uiState.update { it.copy(isScanning = false, isProcessingPhoto = true, errorMessage = null) }

        viewModelScope.launch {
            val decodeResult = runCatching {
                withContext(ioDispatcher) {
                    imageBarcodeDecoder.decodeFromBitmap(bitmap)
                }
            }
            if (decodeResult.isFailure) {
                isScanningGate.set(true)
                _uiState.update {
                    it.copy(
                        isScanning = true,
                        isProcessingPhoto = false,
                        errorMessage = "Errore durante l'analisi della foto: ${decodeResult.exceptionOrNull()?.localizedMessage ?: "errore sconosciuto"}"
                    )
                }
                return@launch
            }
            val rawBarcodes = decodeResult.getOrDefault(emptyList())

            val classifiedList = rawBarcodes
                .map { it to barcodeClassifier.classify(it) }
                .filter { (_, c) -> c !is ClassifiedBarcode.IgnoredOpticalStampSerial }

            if (classifiedList.isEmpty()) {
                isScanningGate.set(true)
                _uiState.update {
                    it.copy(
                        isScanning = true,
                        isProcessingPhoto = false,
                        errorMessage = "Nessun DataMatrix o codice a barre rilevato nella foto. Prova con un'immagine più nitida o ravvicinata."
                    )
                }
                return@launch
            }

            val gs1Entry = classifiedList.firstOrNull { it.second is ClassifiedBarcode.Gs1DataMatrix }
            val code32Entry = classifiedList.firstOrNull { it.second is ClassifiedBarcode.ItalianCode32Aic }
            val eanEntry = classifiedList.firstOrNull { it.second is ClassifiedBarcode.EanOrMinsan }

            val (mergedData, isCode32, rawFallback) = when {
                gs1Entry != null -> {
                    val gs1 = (gs1Entry.second as ClassifiedBarcode.Gs1DataMatrix).data
                    val code32Aic = (code32Entry?.second as? ClassifiedBarcode.ItalianCode32Aic)?.aic
                    val mergedAic = gs1.aic ?: code32Aic
                    val merged = gs1.copy(
                        aic = mergedAic,
                        hasAic = mergedAic != null
                    )
                    Triple(merged, code32Entry != null, null)
                }
                code32Entry != null -> {
                    val (data, flag) = toGs1AndFlag(code32Entry.second, code32Entry.first)
                    Triple(data, flag, null)
                }
                eanEntry != null -> {
                    val (data, flag) = toGs1AndFlag(eanEntry.second, eanEntry.first)
                    Triple(data, flag, null)
                }
                else -> {
                    val first = classifiedList.first()
                    val (data, flag) = toGs1AndFlag(first.second, first.first)
                    Triple(data, flag, first.first)
                }
            }

            _uiState.update { it.copy(isProcessingPhoto = false) }
            if (_uiState.value.isWaitingForExpiryScan) {
                mergeExpiryScanAndReturn(mergedData)
                return@launch
            }
            lookupAndShowResult(
                parsedData = mergedData,
                isCode32 = isCode32,
                rawFallback = rawFallback
            )
        }
    }

    private fun toGs1AndFlag(classified: ClassifiedBarcode, rawValue: String): Pair<Gs1BarcodeData, Boolean> {
        return when (classified) {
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
            is ClassifiedBarcode.IgnoredOpticalStampSerial -> Gs1BarcodeData(rawContent = rawValue) to false
        }
    }

    private fun lookupAndShowResult(
        parsedData: Gs1BarcodeData,
        isCode32: Boolean,
        rawFallback: String?
    ) {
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

            if (deviceMatch == null && !rawFallback.isNullOrBlank()) {
                deviceMatch = medicalDeviceRepository.findDeviceByCodeOrGtin(rawFallback.trim())
            }

            if (deviceMatch != null) {
                val cndText = listOfNotNull(
                    deviceMatch.fabbricante,
                    deviceMatch.classificazioneCnd?.let { "CND: $it" }
                ).joinToString(" • ")

                _uiState.update {
                    it.copy(
                        matchedAifaMedicine = null,
                        matchedMedicalDevice = deviceMatch,
                        duplicateSerialMedicineName = duplicateName,
                        manualName = deviceMatch.denominazioneCommerciale,
                        manualActiveIngredient = cndText,
                        manualNotes = "",
                        showResultDialog = true
                    )
                }
            } else {
                // 3. Local learned-barcode recall: if the user previously saved a product with this
                //    AIC / MINSAN / GTIN (e.g. an RDM medical device), auto-prefill its details offline.
                val previous = listOfNotNull(aic, gtin)
                    .firstNotNullOfOrNull { code -> userMedicineRepository.findLatestByAic(code) }

                _uiState.update {
                    it.copy(
                        matchedAifaMedicine = null,
                        matchedMedicalDevice = null,
                        duplicateSerialMedicineName = duplicateName,
                        manualName = previous?.name ?: "",
                        manualActiveIngredient = previous?.activeIngredient ?: "",
                        manualNotes = previous?.notes ?: "",
                        showResultDialog = true
                    )
                }
            }
        }
    }

    fun onManualNameChanged(name: String) {
        _uiState.update { it.copy(manualName = name) }
        val query = name.trim()
        if (query.length < 3) {
            _uiState.update { it.copy(aifaSuggestions = emptyList(), deviceSuggestions = emptyList()) }
            return
        }
        viewModelScope.launch {
            val aifaMatches = runCatching { aifaCatalogRepository.searchMedicines(query, limit = 4) }
                .getOrDefault(emptyList())
            val deviceMatches = runCatching { medicalDeviceRepository.searchDevices(query, limit = 4) }
                .getOrDefault(emptyList())
            _uiState.update {
                if (it.manualName.trim() == query) {
                    it.copy(aifaSuggestions = aifaMatches, deviceSuggestions = deviceMatches)
                } else {
                    it
                }
            }
        }
    }

    fun selectAifaSuggestion(medicine: AifaMedicine) {
        _uiState.update {
            it.copy(
                matchedAifaMedicine = medicine,
                matchedMedicalDevice = null,
                aifaSuggestions = emptyList(),
                deviceSuggestions = emptyList(),
                manualName = medicine.denominazione,
                manualActiveIngredient = medicine.principioAttivo ?: ""
            )
        }
    }

    fun selectDeviceSuggestion(device: MedicalDevice) {
        val cndText = listOfNotNull(
            device.fabbricante,
            device.classificazioneCnd?.let { "CND: $it" }
        ).joinToString(" • ")
        _uiState.update {
            it.copy(
                matchedAifaMedicine = null,
                matchedMedicalDevice = device,
                aifaSuggestions = emptyList(),
                deviceSuggestions = emptyList(),
                manualName = device.denominazioneCommerciale,
                manualActiveIngredient = cndText,
                manualNotes = ""
            )
        }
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

    /**
     * Switches the scanner into follow-up mode to capture a missing expiry date / lot from
     * another side of the same package (e.g. GS1 DataMatrix after reading Code 32).
     */
    fun startExpiryFollowUpScan() {
        isScanningGate.set(true)
        _uiState.update {
            it.copy(
                isScanning = true,
                isWaitingForExpiryScan = true,
                showResultDialog = false,
                errorMessage = null
            )
        }
    }

    fun cancelExpiryFollowUpScan() {
        isScanningGate.set(false)
        _uiState.update {
            it.copy(
                isScanning = false,
                isWaitingForExpiryScan = false,
                showResultDialog = true
            )
        }
    }

    private fun mergeExpiryScanAndReturn(followUp: Gs1BarcodeData) {
        val existing = _uiState.value.scannedBarcodeData
        if (followUp.expirationDate == null && followUp.lotNumber.isNullOrBlank()) {
            // Keep scanning for a code that actually contains expiry/lot information
            isScanningGate.set(true)
            return
        }
        val merged = (existing ?: followUp).copy(
            gtin = existing?.gtin ?: followUp.gtin,
            expirationDate = followUp.expirationDate ?: existing?.expirationDate,
            lotNumber = followUp.lotNumber ?: existing?.lotNumber,
            serialNumber = followUp.serialNumber ?: existing?.serialNumber
        )
        _uiState.update {
            it.copy(
                isScanning = false,
                isWaitingForExpiryScan = false,
                scannedBarcodeData = merged,
                manualExpiryDate = merged.expirationDate ?: it.manualExpiryDate,
                showResultDialog = true
            )
        }
    }

    fun resumeScanning() {
        isScanningGate.set(true)
        _uiState.update {
            it.copy(
                isScanning = true,
                isProcessingPhoto = false,
                isWaitingForExpiryScan = false,
                scannedBarcodeData = null,
                isCode32Scan = false,
                duplicateSerialMedicineName = null,
                matchedAifaMedicine = null,
                matchedMedicalDevice = null,
                aifaSuggestions = emptyList(),
                deviceSuggestions = emptyList(),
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
