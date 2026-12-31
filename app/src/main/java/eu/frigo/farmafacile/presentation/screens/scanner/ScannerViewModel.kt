package eu.frigo.farmafacile.presentation.screens.scanner

import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.frigo.farmafacile.core.barcode.BarcodeFusionMerger
import eu.frigo.farmafacile.core.barcode.ClassifiedBarcode
import eu.frigo.farmafacile.core.barcode.PharmaBarcodeClassifier
import eu.frigo.farmafacile.core.expiry.ExpiryParseConfidence
import eu.frigo.farmafacile.core.expiry.ExpiryTextParser
import eu.frigo.farmafacile.core.expiry.ParsedExpiryText
import eu.frigo.farmafacile.core.gs1.Gs1BarcodeData
import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import eu.frigo.farmafacile.core.scanner.BarcodeFrameAnalyzerFactory
import eu.frigo.farmafacile.core.scanner.ImageBarcodeDecoder
import eu.frigo.farmafacile.core.scanner.ImageTextRecognizer
import eu.frigo.farmafacile.core.scanner.TextOcrFrameAnalyzerFactory
import eu.frigo.farmafacile.di.IoDispatcher
import eu.frigo.farmafacile.domain.model.AifaMedicine
import eu.frigo.farmafacile.domain.model.MedicalDevice
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import eu.frigo.farmafacile.presentation.navigation.Screen
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

enum class ExpiryScanSource {
    /** Simultaneously scans both printed/embossed text (`SCAD`/`EXP`) and GS1 DataMatrix. */
    ALL,
    /** Scans only printed/embossed text (e.g., `SCAD 05/2028`, `2028/05`). */
    TEXT_OCR,
    /** Scans only GS1 DataMatrix barcodes. */
    DATAMATRIX
}

data class ScannerUiState(
    val isScanning: Boolean = true,
    val isProcessingPhoto: Boolean = false,
    val isExpiryOnlyMode: Boolean = false,
    val isWaitingForExpiryScan: Boolean = false,
    val expiryScanSource: ExpiryScanSource = ExpiryScanSource.ALL,
    val liveExpiryCandidate: ParsedExpiryText? = null,
    val ocrMatchedExpiryText: String? = null,
    val capturedExpiryForCaller: LocalDate? = null,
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
) {
    val isExpiryCaptureActive: Boolean
        get() = isWaitingForExpiryScan || isExpiryOnlyMode
}

@HiltViewModel
class ScannerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    val barcodeAnalyzerFactory: BarcodeFrameAnalyzerFactory,
    val textOcrAnalyzerFactory: TextOcrFrameAnalyzerFactory,
    private val imageBarcodeDecoder: ImageBarcodeDecoder,
    private val imageTextRecognizer: ImageTextRecognizer,
    private val barcodeClassifier: PharmaBarcodeClassifier,
    private val expiryTextParser: ExpiryTextParser,
    private val aifaCatalogRepository: AifaCatalogRepository,
    private val medicalDeviceRepository: MedicalDeviceRepository,
    private val userMedicineRepository: UserMedicineRepository,
    private val reminderScheduler: ReminderScheduler,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : ViewModel() {

    val listId: String = checkNotNull(savedStateHandle["listId"])
    private val initialExpiryOnlyMode: Boolean =
        savedStateHandle.get<String>("mode") == Screen.Scanner.MODE_EXPIRY_ONLY

    private val isScanningGate = AtomicBoolean(true)
    private val fusionLock = Any()
    private val pendingFusionBarcodes = LinkedHashSet<String>()
    private var fusionTimerJob: Job? = null
    private var fusionTimerIsUnknownOnly: Boolean = false
    private val ocrCandidateLock = Any()
    private var lastOcrCandidateDate: LocalDate? = null
    private var consecutiveOcrHits: Int = 0

    private val _uiState = MutableStateFlow(
        ScannerUiState(isExpiryOnlyMode = initialExpiryOnlyMode)
    )
    val uiState: StateFlow<ScannerUiState> = _uiState.asStateFlow()

    fun setExpiryScanSource(source: ExpiryScanSource) {
        resetOcrStability()
        _uiState.update { it.copy(expiryScanSource = source, liveExpiryCandidate = null) }
    }

    fun onBarcodeScanned(rawValue: String) {
        onBarcodesScanned(listOf(rawValue))
    }

    /**
     * Processes one or more raw barcodes detected in a live camera frame.
     *
     * In normal product mode, applies a silent multi-barcode fusion window:
     * - If the merged data already contains both AIC and expiry date, finalizes immediately (0 ms).
     * - If only a partial structured code is available (e.g. Code 32 / IPZS DataMatrix without expiry,
     *   or GS1 without AIC), silently accumulates additional frames for [FUSION_WINDOW_MS] so adjacent
     *   DataMatrix/barcodes on the same box are merged automatically.
     * - If only an unknown barcode is seen (e.g. a promotional QR near the optical stamp), waits
     *   [UNKNOWN_FALLBACK_WINDOW_MS] before falling back so real pharma codes take priority.
     */
    fun onBarcodesScanned(rawValues: List<String>) {
        if (rawValues.isEmpty()) return
        val currentState = _uiState.value
        if (currentState.isExpiryCaptureActive && currentState.expiryScanSource == ExpiryScanSource.TEXT_OCR) {
            return
        }

        if (currentState.isExpiryCaptureActive) {
            // Atomic check-and-set prevents concurrent camera frames from completing expiry capture twice
            if (!isScanningGate.compareAndSet(true, false)) return
            val merged = BarcodeFusionMerger.merge(rawValues, barcodeClassifier)
            if (merged == null) {
                isScanningGate.set(true)
                return
            }
            if (currentState.isExpiryOnlyMode) {
                val foundExpiry = merged.data.expirationDate
                if (foundExpiry != null) {
                    resetOcrStability()
                    _uiState.update {
                        it.copy(
                            isScanning = false,
                            liveExpiryCandidate = null,
                            capturedExpiryForCaller = foundExpiry
                        )
                    }
                } else {
                    isScanningGate.set(true)
                }
            } else {
                mergeExpiryScanAndReturn(merged.data)
            }
            return
        }

        if (!isScanningGate.get()) return

        val relevant = rawValues
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { barcodeClassifier.classify(it) !is ClassifiedBarcode.IgnoredOpticalStampSerial }
            .toList()
        if (relevant.isEmpty()) return

        val immediateResult = synchronized(fusionLock) {
            if (!isScanningGate.get()) return
            pendingFusionBarcodes.addAll(relevant)
            val merged = BarcodeFusionMerger.merge(pendingFusionBarcodes, barcodeClassifier) ?: return

            if (merged.isCompleteForFastFinalize) {
                if (isScanningGate.compareAndSet(true, false)) {
                    fusionTimerJob?.cancel()
                    fusionTimerJob = null
                    fusionTimerIsUnknownOnly = false
                    pendingFusionBarcodes.clear()
                    merged
                } else {
                    null
                }
            } else if (merged.hasStructuredCode) {
                if (fusionTimerJob == null || !fusionTimerJob!!.isActive || fusionTimerIsUnknownOnly) {
                    fusionTimerJob?.cancel()
                    fusionTimerIsUnknownOnly = false
                    fusionTimerJob = scheduleFusionFinalize(FUSION_WINDOW_MS)
                }
                null
            } else {
                if (fusionTimerJob == null || !fusionTimerJob!!.isActive) {
                    fusionTimerIsUnknownOnly = true
                    fusionTimerJob = scheduleFusionFinalize(UNKNOWN_FALLBACK_WINDOW_MS)
                }
                null
            }
        }

        if (immediateResult != null) {
            lookupAndShowResult(
                parsedData = immediateResult.data,
                isCode32 = immediateResult.isCode32Scan,
                rawFallback = immediateResult.rawUnknownFallback
            )
        }
    }

    private fun scheduleFusionFinalize(delayMs: Long): Job {
        return viewModelScope.launch {
            delay(delayMs)
            val merged = synchronized(fusionLock) {
                if (!isScanningGate.compareAndSet(true, false)) return@launch
                fusionTimerJob = null
                fusionTimerIsUnknownOnly = false
                val snapshot = pendingFusionBarcodes.toList()
                pendingFusionBarcodes.clear()
                BarcodeFusionMerger.merge(snapshot, barcodeClassifier)
            }
            if (merged == null) {
                isScanningGate.set(true)
                return@launch
            }
            lookupAndShowResult(
                parsedData = merged.data,
                isCode32 = merged.isCode32Scan,
                rawFallback = merged.rawUnknownFallback
            )
        }
    }

    private fun resetFusionWindow() {
        synchronized(fusionLock) {
            fusionTimerJob?.cancel()
            fusionTimerJob = null
            fusionTimerIsUnknownOnly = false
            pendingFusionBarcodes.clear()
        }
    }

    override fun onCleared() {
        resetFusionWindow()
        super.onCleared()
    }

    /**
     * Handles OCR text read from a live camera frame when capturing an expiry date from the box.
     * Requires multi-frame consensus (2 hits for explicit `SCAD`/`EXP` labels, 3 for unlabeled dates)
     * to guard against transient misreads on embossed text, while surfacing a live tap-to-confirm chip.
     */
    fun onTextOcrScanned(rawText: String, referenceDate: LocalDate = LocalDate.now()) {
        val currentState = _uiState.value
        if (!currentState.isExpiryCaptureActive ||
            !currentState.isScanning ||
            currentState.expiryScanSource == ExpiryScanSource.DATAMATRIX ||
            !isScanningGate.get()
        ) {
            return
        }

        val parsed = expiryTextParser.parse(rawText, referenceDate) ?: return

        val shouldAutoConfirm = synchronized(ocrCandidateLock) {
            if (lastOcrCandidateDate == parsed.expiryDate) {
                consecutiveOcrHits++
            } else {
                lastOcrCandidateDate = parsed.expiryDate
                consecutiveOcrHits = 1
            }
            val requiredHits = if (parsed.confidence == ExpiryParseConfidence.HIGH) {
                HIGH_CONFIDENCE_REQUIRED_HITS
            } else {
                MEDIUM_CONFIDENCE_REQUIRED_HITS
            }
            consecutiveOcrHits >= requiredHits
        }

        _uiState.update { it.copy(liveExpiryCandidate = parsed) }

        if (shouldAutoConfirm) {
            confirmLiveExpiryCandidate(parsed)
        }
    }

    /**
     * Confirms a live OCR expiry candidate (either automatically after multi-frame consensus
     * or immediately when the user taps the live preview chip).
     */
    fun confirmLiveExpiryCandidate(candidate: ParsedExpiryText? = _uiState.value.liveExpiryCandidate) {
        val parsed = candidate ?: return
        if (!isScanningGate.compareAndSet(true, false)) return
        applyCapturedOcrExpiry(parsed)
    }

    private fun applyCapturedOcrExpiry(parsed: ParsedExpiryText) {
        resetOcrStability()
        val currentState = _uiState.value
        if (currentState.isExpiryOnlyMode) {
            _uiState.update {
                it.copy(
                    isScanning = false,
                    isProcessingPhoto = false,
                    liveExpiryCandidate = null,
                    capturedExpiryForCaller = parsed.expiryDate
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    isScanning = false,
                    isProcessingPhoto = false,
                    isWaitingForExpiryScan = false,
                    liveExpiryCandidate = null,
                    scannedBarcodeData = it.scannedBarcodeData?.copy(expirationDate = null),
                    manualExpiryDate = parsed.expiryDate,
                    ocrMatchedExpiryText = parsed.matchedText,
                    showResultDialog = true
                )
            }
        }
    }

    private fun resetOcrStability() {
        synchronized(ocrCandidateLock) {
            lastOcrCandidateDate = null
            consecutiveOcrHits = 0
        }
    }

    /**
     * Decodes all barcodes present in a user-selected photo [bitmap] and merges complementary
     * codes (e.g., GS1 DataMatrix with GTIN/expiry/lot + Italian Code 32 with AIC/MINSAN).
     * When capturing an expiry date or when decoded barcodes lack an expiry date, also runs
     * offline OCR to extract printed/embossed `SCAD` / `EXP` dates from the box.
     */
    fun onPhotoSelected(bitmap: Bitmap) {
        isScanningGate.set(false)
        resetFusionWindow()
        resetOcrStability()
        _uiState.update {
            it.copy(
                isScanning = false,
                isProcessingPhoto = true,
                liveExpiryCandidate = null,
                errorMessage = null
            )
        }

        viewModelScope.launch {
            val stateSnapshot = _uiState.value
            if (stateSnapshot.isExpiryCaptureActive) {
                handleExpiryPhoto(bitmap, stateSnapshot)
                return@launch
            }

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
            val merged = BarcodeFusionMerger.merge(rawBarcodes, barcodeClassifier)

            if (merged == null) {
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

            val mergedData = merged.data
            val isCode32 = merged.isCode32Scan
            val rawFallback = merged.rawUnknownFallback

            // If the photo contains a product barcode without an embedded expiry date (e.g. Code 32),
            // opportunistically run OCR on the same photo to see if "SCAD MM/YYYY" is also visible.
            val photoOcrExpiry: ParsedExpiryText? = if (mergedData.expirationDate == null) {
                runCatching {
                    withContext(ioDispatcher) {
                        val text = imageTextRecognizer.recognizeText(bitmap)
                        expiryTextParser.parse(text)
                    }
                }.getOrNull()
            } else {
                null
            }

            _uiState.update { it.copy(isProcessingPhoto = false) }
            lookupAndShowResult(
                parsedData = mergedData,
                isCode32 = isCode32,
                rawFallback = rawFallback,
                ocrExpiry = photoOcrExpiry
            )
        }
    }

    private suspend fun handleExpiryPhoto(bitmap: Bitmap, stateSnapshot: ScannerUiState) {
        // 1. Try GS1 DataMatrix first unless user explicitly chose Text OCR only
        if (stateSnapshot.expiryScanSource != ExpiryScanSource.TEXT_OCR) {
            val rawBarcodes = runCatching {
                withContext(ioDispatcher) { imageBarcodeDecoder.decodeFromBitmap(bitmap) }
            }.getOrDefault(emptyList())

            val gs1WithExpiry = rawBarcodes
                .map { it to barcodeClassifier.classify(it) }
                .map { (raw, cls) -> toGs1AndFlag(cls, raw).first }
                .firstOrNull { it.expirationDate != null || !it.lotNumber.isNullOrBlank() }

            if (gs1WithExpiry != null) {
                if (stateSnapshot.isExpiryOnlyMode && gs1WithExpiry.expirationDate != null) {
                    _uiState.update {
                        it.copy(
                            isProcessingPhoto = false,
                            isScanning = false,
                            capturedExpiryForCaller = gs1WithExpiry.expirationDate
                        )
                    }
                    return
                } else if (!stateSnapshot.isExpiryOnlyMode) {
                    _uiState.update { it.copy(isProcessingPhoto = false) }
                    mergeExpiryScanAndReturn(gs1WithExpiry)
                    return
                }
            }
        }

        // 2. Fallback (or primary when TEXT_OCR selected): run offline OCR for printed/embossed SCAD text
        if (stateSnapshot.expiryScanSource != ExpiryScanSource.DATAMATRIX) {
            val ocrTextResult = runCatching {
                withContext(ioDispatcher) { imageTextRecognizer.recognizeText(bitmap) }
            }
            val parsedExpiry = ocrTextResult.getOrNull()?.let { expiryTextParser.parse(it) }
            if (parsedExpiry != null) {
                applyCapturedOcrExpiry(parsedExpiry)
                return
            }
        }

        isScanningGate.set(true)
        _uiState.update {
            it.copy(
                isScanning = true,
                isProcessingPhoto = false,
                errorMessage = "Nessuna data di scadenza rilevata nella foto (né DataMatrix né testo SCAD/EXP). Prova con una foto più nitida o con più luce."
            )
        }
    }

    private fun toGs1AndFlag(classified: ClassifiedBarcode, rawValue: String): Pair<Gs1BarcodeData, Boolean> {
        return when (classified) {
            is ClassifiedBarcode.Gs1DataMatrix -> classified.data to false
            is ClassifiedBarcode.ItalianCode32Aic -> Gs1BarcodeData(
                rawContent = rawValue,
                aic = classified.aic,
                serialNumber = classified.serialNumber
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
        rawFallback: String?,
        ocrExpiry: ParsedExpiryText? = null
    ) {
        _uiState.update {
            it.copy(
                isScanning = false,
                scannedBarcodeData = parsedData,
                isCode32Scan = isCode32,
                manualExpiryDate = parsedData.expirationDate ?: ocrExpiry?.expiryDate,
                ocrMatchedExpiryText = if (parsedData.expirationDate == null) ocrExpiry?.matchedText else null,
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
        _uiState.update {
            it.copy(
                manualExpiryDate = date,
                scannedBarcodeData = it.scannedBarcodeData?.copy(expirationDate = date),
                ocrMatchedExpiryText = if (date == null) null else it.ocrMatchedExpiryText
            )
        }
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
     * another side of the same package (either printed/embossed `SCAD` text or GS1 DataMatrix).
     */
    fun startExpiryFollowUpScan(source: ExpiryScanSource = ExpiryScanSource.ALL) {
        resetFusionWindow()
        isScanningGate.set(true)
        resetOcrStability()
        _uiState.update {
            it.copy(
                isScanning = true,
                isWaitingForExpiryScan = true,
                expiryScanSource = source,
                liveExpiryCandidate = null,
                showResultDialog = false,
                errorMessage = null
            )
        }
    }

    fun cancelExpiryFollowUpScan() {
        resetFusionWindow()
        isScanningGate.set(false)
        resetOcrStability()
        _uiState.update {
            it.copy(
                isScanning = false,
                isWaitingForExpiryScan = false,
                liveExpiryCandidate = null,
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
        resetOcrStability()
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
                liveExpiryCandidate = null,
                ocrMatchedExpiryText = if (merged.expirationDate != null) null else it.ocrMatchedExpiryText,
                scannedBarcodeData = merged,
                manualExpiryDate = merged.expirationDate ?: it.manualExpiryDate,
                showResultDialog = true
            )
        }
    }

    fun resumeScanning() {
        resetFusionWindow()
        isScanningGate.set(true)
        resetOcrStability()
        _uiState.update {
            it.copy(
                isScanning = true,
                isProcessingPhoto = false,
                isWaitingForExpiryScan = false,
                liveExpiryCandidate = null,
                ocrMatchedExpiryText = null,
                capturedExpiryForCaller = null,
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
                expiryDate = state.manualExpiryDate,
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

    companion object {
        private const val HIGH_CONFIDENCE_REQUIRED_HITS = 2
        private const val MEDIUM_CONFIDENCE_REQUIRED_HITS = 3
        internal const val FUSION_WINDOW_MS = 400L
        internal const val UNKNOWN_FALLBACK_WINDOW_MS = 700L
    }
}
