@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class
)

package eu.frigo.farmafacile.presentation.screens.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.frigo.farmafacile.R
import eu.frigo.farmafacile.presentation.theme.ExpiryWarningAmber
import eu.frigo.farmafacile.presentation.theme.ExpiryWarningAmberContainer
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Composable
fun ScannerScreen(
    viewModel: ScannerViewModel,
    onNavigateBack: () -> Unit,
    onExpiryCaptured: (String) -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }

    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var isTorchOn by remember { mutableStateOf(false) }
    var isZoomed2x by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val decodedBitmap = PhotoBitmapLoader.loadFromUri(context, uri)
            if (decodedBitmap != null) {
                viewModel.onPhotoSelected(decodedBitmap)
            } else {
                viewModel.onCameraError("Impossibile leggere l'immagine selezionata.")
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(state.saveSuccess) {
        if (state.saveSuccess) {
            onNavigateBack()
        }
    }

    LaunchedEffect(state.capturedExpiryForCaller) {
        val captured = state.capturedExpiryForCaller ?: return@LaunchedEffect
        onExpiryCaptured(captured.toString())
    }

    val isCodeDetectedAndSearching = !state.isScanning &&
        !state.showResultDialog &&
        !state.isProcessingPhoto &&
        state.scannedBarcodeData != null

    LaunchedEffect(isCodeDetectedAndSearching) {
        if (isCodeDetectedAndSearching) {
            Toast.makeText(
                context,
                context.getString(R.string.scanner_code_read_searching),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(
                            if (state.isExpiryCaptureActive) R.string.scanner_title_expiry
                            else R.string.scanner_title_product
                        ),
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { photoPickerLauncher.launch("image/*") },
                        enabled = !state.isProcessingPhoto
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = "Carica da foto")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (hasCameraPermission) {
                val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
                val barcodeAnalyzer = remember(viewModel) { viewModel.barcodeAnalyzerFactory.create() }
                val textOcrAnalyzer = remember(viewModel) { viewModel.textOcrAnalyzerFactory.create() }
                val latestExpiryCaptureActive by rememberUpdatedState(state.isExpiryCaptureActive)
                val latestExpiryScanSource by rememberUpdatedState(state.expiryScanSource)
                val lastOcrDispatchMs = remember { java.util.concurrent.atomic.AtomicLong(0L) }

                DisposableEffect(barcodeAnalyzer, textOcrAnalyzer) {
                    onDispose {
                        barcodeAnalyzer.close()
                        textOcrAnalyzer.close()
                        cameraExecutor.shutdown()
                    }
                }

                // CameraX Preview and pluggable Barcode + OCR Analyzers (shared across fdroid & play)
                AndroidView(
                    factory = { ctx ->
                        val previewView = PreviewView(ctx)
                        previewViewRef = previewView
                        val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)

                        cameraProviderFuture.addListener({
                            val cameraProvider = cameraProviderFuture.get()
                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }

                            val imageAnalysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                                .also {
                                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                                        if (!latestExpiryCaptureActive) {
                                            barcodeAnalyzer.analyzeBatch(imageProxy) { rawBarcodes ->
                                                viewModel.onBarcodesScanned(rawBarcodes)
                                            }
                                        } else {
                                            when (latestExpiryScanSource) {
                                                ExpiryScanSource.DATAMATRIX -> {
                                                    barcodeAnalyzer.analyzeBatch(imageProxy) { rawBarcodes ->
                                                        viewModel.onBarcodesScanned(rawBarcodes)
                                                    }
                                                }
                                                ExpiryScanSource.TEXT_OCR -> {
                                                    textOcrAnalyzer.analyze(imageProxy) { ocrText ->
                                                        viewModel.onTextOcrScanned(ocrText)
                                                    }
                                                }
                                                ExpiryScanSource.ALL -> {
                                                    val now = System.currentTimeMillis()
                                                    val lastOcr = lastOcrDispatchMs.get()
                                                    if (now - lastOcr >= 380L && lastOcrDispatchMs.compareAndSet(lastOcr, now)) {
                                                        textOcrAnalyzer.analyze(imageProxy) { ocrText ->
                                                            viewModel.onTextOcrScanned(ocrText)
                                                        }
                                                    } else {
                                                        barcodeAnalyzer.analyzeBatch(imageProxy) { rawBarcodes ->
                                                            viewModel.onBarcodesScanned(rawBarcodes)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                            try {
                                cameraProvider.unbindAll()
                                boundCamera = cameraProvider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    imageAnalysis
                                )
                            } catch (e: Exception) {
                                viewModel.onCameraError(
                                    "Impossibile avviare la fotocamera: ${e.localizedMessage ?: "errore sconosciuto"}"
                                )
                            }
                        }, ContextCompat.getMainExecutor(ctx))

                        previewView
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(boundCamera, previewViewRef) {
                            detectTapGestures { offset ->
                                val camera = boundCamera ?: return@detectTapGestures
                                val previewView = previewViewRef ?: return@detectTapGestures
                                val point = previewView.meteringPointFactory.createPoint(offset.x, offset.y)
                                val action = FocusMeteringAction.Builder(point)
                                    .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                    .build()
                                camera.cameraControl.startFocusAndMetering(action)
                            }
                        }
                )

                // Overlay reticle guide + Torch & 2x Zoom controls
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                ) {
                    // Wide horizontal strip reticle in expiry capture mode for `SCAD MM/YYYY` embossed text
                    val reticleModifier = if (state.isExpiryCaptureActive) {
                        Modifier
                            .align(Alignment.Center)
                            .width(300.dp)
                            .height(116.dp)
                    } else {
                        Modifier
                            .align(Alignment.Center)
                            .size(260.dp)
                    }
                    val reticleColor = when {
                        isCodeDetectedAndSearching || state.liveExpiryCandidate != null -> Color(0xFF4CAF50)
                        else -> MaterialTheme.colorScheme.primary
                    }
                    Box(
                        modifier = reticleModifier.border(
                            width = if (isCodeDetectedAndSearching || state.liveExpiryCandidate != null) 4.dp else 2.dp,
                            color = reticleColor,
                            shape = RoundedCornerShape(16.dp)
                        )
                    )

                    // Top-end camera controls: Torch & Zoom 1x/2x
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(24.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val hasFlash = boundCamera?.cameraInfo?.hasFlashUnit() == true
                        if (hasFlash) {
                            IconButton(
                                onClick = {
                                    val next = !isTorchOn
                                    isTorchOn = next
                                    boundCamera?.cameraControl?.enableTorch(next)
                                }
                            ) {
                                Icon(
                                    imageVector = if (isTorchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                    contentDescription = if (isTorchOn) "Spegni torcia" else "Accendi torcia",
                                    tint = if (isTorchOn) Color.Yellow else Color.White
                                )
                            }
                        }

                        TextButton(
                            onClick = {
                                val camera = boundCamera ?: return@TextButton
                                val maxZoom = camera.cameraInfo.zoomState.value?.maxZoomRatio ?: 2f
                                val nextZoomed = !isZoomed2x
                                isZoomed2x = nextZoomed
                                val targetRatio = if (nextZoomed) minOf(2f, maxZoom) else 1f
                                camera.cameraControl.setZoomRatio(targetRatio)
                            }
                        ) {
                            Text(
                                text = if (isZoomed2x) "2×" else "1×",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (state.isExpiryCaptureActive) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(end = 110.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.scanner_waiting_expiry_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (state.isWaitingForExpiryScan) {
                                        TextButton(
                                            onClick = { viewModel.cancelExpiryFollowUpScan() },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                        ) {
                                            Text(stringResource(R.string.action_cancel), fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = state.expiryScanSource == ExpiryScanSource.ALL,
                                    onClick = { viewModel.setExpiryScanSource(ExpiryScanSource.ALL) },
                                    label = { Text(stringResource(R.string.scanner_expiry_mode_auto)) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = Color.Black.copy(alpha = 0.6f),
                                        labelColor = Color.White,
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                )
                                FilterChip(
                                    selected = state.expiryScanSource == ExpiryScanSource.TEXT_OCR,
                                    onClick = { viewModel.setExpiryScanSource(ExpiryScanSource.TEXT_OCR) },
                                    label = { Text(stringResource(R.string.scanner_expiry_mode_text)) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = Color.Black.copy(alpha = 0.6f),
                                        labelColor = Color.White,
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                )
                                FilterChip(
                                    selected = state.expiryScanSource == ExpiryScanSource.DATAMATRIX,
                                    onClick = { viewModel.setExpiryScanSource(ExpiryScanSource.DATAMATRIX) },
                                    label = { Text(stringResource(R.string.scanner_expiry_mode_datamatrix)) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = Color.Black.copy(alpha = 0.6f),
                                        labelColor = Color.White,
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                )
                            }
                        }
                    }

                    // Live OCR tap-to-confirm pill when an expiry candidate is spotted
                    state.liveExpiryCandidate?.let { candidate ->
                        if (state.isExpiryCaptureActive) {
                            Button(
                                onClick = { viewModel.confirmLiveExpiryCandidate(candidate) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF2E7D32),
                                    contentColor = Color.White
                                ),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 96.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        R.string.scanner_live_expiry_confirm,
                                        candidate.matchedText,
                                        candidate.expiryDate.toString()
                                    ),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(
                            if (state.isExpiryCaptureActive) R.string.scanner_expiry_bottom_hint
                            else R.string.scanner_product_bottom_hint
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 24.dp)
                            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            } else {
                // Permission Denied View
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Default.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(64.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Permesso Fotocamera Richiesto",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Per scansionare i codici DataMatrix, Bollini Ottici Code 32 e barcode sulle confezioni è necessario concedere l'accesso alla fotocamera.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text("Concedi Permesso")
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(onClick = { photoPickerLauncher.launch("image/*") }) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Carica da foto")
                    }
                }
            }

            if (state.isProcessingPhoto) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center
                ) {
                    Card {
                        Row(
                            modifier = Modifier.padding(20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            Text("Analisi foto in corso...", fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            // Scanned Item Modal Dialog (Medicine, Medical Device, or Manual)
            if (state.showResultDialog) {
                ScanResultDialog(
                    state = state,
                    onManualNameChange = { viewModel.onManualNameChanged(it) },
                    onManualAiChange = { viewModel.onManualActiveIngredientChanged(it) },
                    onManualExpiryChange = { viewModel.onManualExpiryDateChanged(it) },
                    onRescanBarcode = { viewModel.resumeScanning() },
                    onScanExpiryLater = { viewModel.startExpiryFollowUpScan() },
                    onSelectAifaSuggestion = { viewModel.selectAifaSuggestion(it) },
                    onSelectDeviceSuggestion = { viewModel.selectDeviceSuggestion(it) },
                    onQuantityChange = { viewModel.onQuantityChanged(it) },
                    onNotesChange = { viewModel.onNotesChanged(it) },
                    onConfirm = { viewModel.saveMedicine() },
                    onDismiss = { viewModel.resumeScanning() }
                )
            }

            state.errorMessage?.let { error ->
                AlertDialog(
                    onDismissRequest = { viewModel.clearError() },
                    title = { Text("Attenzione") },
                    text = { Text(error) },
                    confirmButton = {
                        TextButton(onClick = { viewModel.clearError() }) {
                            Text("OK")
                        }
                    }
                )
            }
        }
    }
}

@Composable
fun ScanResultDialog(
    state: ScannerUiState,
    onManualNameChange: (String) -> Unit,
    onManualAiChange: (String) -> Unit,
    onManualExpiryChange: (LocalDate?) -> Unit,
    onRescanBarcode: () -> Unit = {},
    onScanExpiryLater: () -> Unit = {},
    onSelectAifaSuggestion: (eu.frigo.farmafacile.domain.model.AifaMedicine) -> Unit,
    onSelectDeviceSuggestion: (eu.frigo.farmafacile.domain.model.MedicalDevice) -> Unit,
    onQuantityChange: (Int) -> Unit,
    onNotesChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val parsed = state.scannedBarcodeData
    val aifa = state.matchedAifaMedicine
    val device = state.matchedMedicalDevice

    val dialogTitle = when {
        aifa != null -> "Farmaco AIFA Riconosciuto"
        device != null -> "Dispositivo Medico Riconosciuto"
        else -> "Dati Scansionati"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = dialogTitle,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.isCode32Scan) {
                    AssistChip(
                        onClick = {},
                        label = { Text("Bollino Ottico Italiano (Code 32)") },
                        leadingIcon = {
                            Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                }

                // Non-blocking duplicate serial number warning (GS1 AI 21)
                state.duplicateSerialMedicineName?.let { existingName ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ExpiryWarningAmberContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Attenzione: questa stessa confezione (seriale ${parsed?.serialNumber}) è già presente nella lista come \"$existingName\".",
                            color = ExpiryWarningAmber,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }

                when {
                    aifa != null -> {
                        Text(
                            text = aifa.denominazione,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        aifa.principioAttivo?.let {
                            Text(text = "Principio attivo: $it", style = MaterialTheme.typography.bodySmall)
                        }
                        Text(text = "Forma/Confezione: ${aifa.descrizione}", style = MaterialTheme.typography.bodySmall)
                        aifa.ditta?.let {
                            Text(text = "Ditta: $it", style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    device != null -> {
                        Text(
                            text = device.denominazioneCommerciale,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        device.fabbricante?.let {
                            Text(text = "Fabbricante: $it", style = MaterialTheme.typography.bodySmall)
                        }
                        device.codiceCatalogo?.let {
                            Text(text = "Cod. Fabbricante / REF: $it", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        device.classificazioneCnd?.let { cnd ->
                            Text(text = "CND: $cnd ${device.descrizioneCnd ?: ""}", style = MaterialTheme.typography.bodySmall)
                        }
                        Text(text = "Repertorio RDM: ${device.rdmId}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    }

                    else -> {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = ExpiryWarningAmberContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (parsed?.hasAic == true)
                                    "Codice AIC non trovato nel catalogo offline. Inserisci il nome manualmente."
                                else
                                    "Codice identificativo non trovato nei cataloghi offline. Inserisci il nome manualmente.",
                                color = ExpiryWarningAmber,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(8.dp)
                            )
                        }

                        OutlinedTextField(
                            value = state.manualName,
                            onValueChange = onManualNameChange,
                            label = { Text("Nome del farmaco / dispositivo *") },
                            placeholder = { Text("Digita per cercare nei cataloghi AIFA/RDM...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (state.aifaSuggestions.isNotEmpty() || state.deviceSuggestions.isNotEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Suggerimenti dai cataloghi offline:",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                state.aifaSuggestions.forEach { suggestion ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        tonalElevation = 2.dp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onSelectAifaSuggestion(suggestion) }
                                    ) {
                                        Column(modifier = Modifier.padding(8.dp)) {
                                            Text(
                                                text = suggestion.denominazione,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = "AIFA • ${suggestion.principioAttivo ?: suggestion.descrizione}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                state.deviceSuggestions.forEach { deviceSug ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        tonalElevation = 2.dp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onSelectDeviceSuggestion(deviceSug) }
                                    ) {
                                        Column(modifier = Modifier.padding(8.dp)) {
                                            Text(
                                                text = deviceSug.denominazioneCommerciale,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = "RDM ${deviceSug.rdmId} • ${deviceSug.fabbricante ?: ""}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = state.manualActiveIngredient,
                            onValueChange = onManualAiChange,
                            label = { Text("Principio attivo o dettagli (opzionale)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                // Extracted Barcode Fields Summary
                val effectiveExpiry = state.manualExpiryDate ?: parsed?.expirationDate
                parsed?.manufacturerCode?.let {
                    Text(text = "Cod. Articolo Fabbricante (AI 240): $it", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
                parsed?.aic?.let {
                    Text(text = "Codice AIC: $it", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                }
                parsed?.gtin?.let {
                    Text(text = "GTIN / UDI-DI: $it", style = MaterialTheme.typography.bodySmall)
                }
                effectiveExpiry?.let {
                    Text(text = "Data di scadenza: $it", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                }
                parsed?.lotNumber?.let {
                    Text(text = "Lotto: $it", style = MaterialTheme.typography.bodySmall)
                }
                parsed?.serialNumber?.let {
                    Text(text = "Seriale: $it", style = MaterialTheme.typography.bodySmall)
                }

                // Always allow re-scanning the product barcode / DataMatrix if the scan was wrong
                OutlinedButton(
                    onClick = onRescanBarcode,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.scanner_rescan_barcode))
                }

                // Always allow scanning / re-scanning or adjusting the expiry date (even if pre-filled from DataMatrix)
                state.ocrMatchedExpiryText?.let { ocrSnippet ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.scanner_ocr_expiry_badge,
                                    ocrSnippet,
                                    state.manualExpiryDate?.toString().orEmpty()
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = stringResource(R.string.scanner_ocr_verify_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onScanExpiryLater,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        stringResource(
                            if (effectiveExpiry != null) R.string.scanner_rescan_expiry
                            else R.string.scanner_scan_expiry_later
                        )
                    )
                }

                QuickMonthYearExpiryPicker(
                    selectedDate = effectiveExpiry,
                    onDateSelected = onManualExpiryChange
                )

                // Quantity and Notes
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Quantità:")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { onQuantityChange(state.manualQuantity - 1) }) {
                            Icon(Icons.Default.Remove, contentDescription = "Diminuisci quantità")
                        }
                        Text("${state.manualQuantity}", fontWeight = FontWeight.Bold)
                        IconButton(onClick = { onQuantityChange(state.manualQuantity + 1) }) {
                            Icon(Icons.Default.Add, contentDescription = "Aumenta quantità")
                        }
                    }
                }

                OutlinedTextField(
                    value = state.manualNotes,
                    onValueChange = onNotesChange,
                    label = { Text("Note personali (opzionale)") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !state.isSaving
            ) {
                if (state.isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White)
                } else {
                    Text("Salva nella Lista")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annulla")
            }
        }
    )
}

/**
 * 2-tap FOSS Compose Month/Year expiry selector (defaults to last day of the chosen month).
 */
@Composable
fun QuickMonthYearExpiryPicker(
    selectedDate: LocalDate?,
    onDateSelected: (LocalDate?) -> Unit
) {
    val currentYear = remember { LocalDate.now().year }
    val years = remember(currentYear, selectedDate) {
        val minYear = minOf(currentYear, selectedDate?.year ?: currentYear)
        val maxYear = maxOf(currentYear + 6, selectedDate?.year ?: (currentYear + 6))
        (minYear..maxYear).toList()
    }
    val months = remember { (1..12).toList() }

    var chosenYear by remember(selectedDate) { mutableStateOf(selectedDate?.year ?: currentYear) }
    var chosenMonth by remember(selectedDate) { mutableStateOf(selectedDate?.monthValue) }

    val yearListState = rememberLazyListState(
        initialFirstVisibleItemIndex = selectedDate
            ?.let { years.indexOf(it.year) }
            ?.takeIf { it >= 0 }
            ?.let { (it - 1).coerceAtLeast(0) }
            ?: 0
    )
    val monthListState = rememberLazyListState(
        initialFirstVisibleItemIndex = selectedDate
            ?.let { months.indexOf(it.monthValue) }
            ?.takeIf { it >= 0 }
            ?.let { (it - 1).coerceAtLeast(0) }
            ?: 0
    )

    LaunchedEffect(selectedDate, years) {
        val date = selectedDate ?: return@LaunchedEffect
        val yearIndex = years.indexOf(date.year)
        if (yearIndex >= 0) {
            yearListState.animateScrollToItem((yearIndex - 1).coerceAtLeast(0))
        }
        val monthIndex = months.indexOf(date.monthValue)
        if (monthIndex >= 0) {
            monthListState.animateScrollToItem((monthIndex - 1).coerceAtLeast(0))
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Scadenza rapida (Mese/Anno):",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            if (selectedDate != null) {
                TextButton(
                    onClick = {
                        chosenMonth = null
                        onDateSelected(null)
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("Rimuovi")
                }
            }
        }

        if (selectedDate != null) {
            val isEndOfMonth = selectedDate.dayOfMonth == YearMonth.from(selectedDate).lengthOfMonth()
            Text(
                text = if (isEndOfMonth) "Selezionata: $selectedDate (fine mese)" else "Selezionata: $selectedDate",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
        }

        // Year row (auto-scrolls to the recognized / selected year chip)
        LazyRow(
            state = yearListState,
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(years, key = { it }) { year ->
                FilterChip(
                    selected = chosenYear == year,
                    onClick = {
                        chosenYear = year
                        chosenMonth?.let { month ->
                            onDateSelected(YearMonth.of(year, month).atEndOfMonth())
                        }
                    },
                    label = { Text(year.toString()) }
                )
            }
        }

        // Month row (auto-scrolls to the recognized / selected month chip)
        LazyRow(
            state = monthListState,
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(months, key = { it }) { month ->
                FilterChip(
                    selected = chosenMonth == month,
                    onClick = {
                        chosenMonth = month
                        onDateSelected(YearMonth.of(chosenYear, month).atEndOfMonth())
                    },
                    label = { Text(month.toString().padStart(2, '0')) }
                )
            }
        }
    }
}
