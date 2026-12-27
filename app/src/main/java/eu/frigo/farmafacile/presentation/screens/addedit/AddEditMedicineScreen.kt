package eu.frigo.farmafacile.presentation.screens.addedit

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.frigo.farmafacile.R
import eu.frigo.farmafacile.core.utils.EffectiveExpiryCalculator
import eu.frigo.farmafacile.data.local.LocalLeafletStorage
import eu.frigo.farmafacile.domain.model.DosageSchedule
import eu.frigo.farmafacile.domain.model.DosageScheduleMode
import eu.frigo.farmafacile.domain.model.IntervalAnchorMode
import java.time.DayOfWeek
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditMedicineScreen(
    viewModel: AddEditMedicineViewModel,
    onNavigateBack: () -> Unit,
    onScanExpiry: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.saveSuccess) {
        if (state.saveSuccess) {
            onNavigateBack()
        }
    }

    LaunchedEffect(state.anotherBoxSavedMessage) {
        val msg = state.anotherBoxSavedMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearAnotherBoxMessage()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (state.medicineId == null) "Aggiungi Farmaco" else "Modifica Farmaco",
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
                        onClick = { viewModel.save() },
                        enabled = !state.isSaving
                    ) {
                        Icon(Icons.Default.Check, contentDescription = "Salva", tint = MaterialTheme.colorScheme.primary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // General Info Section
            Text("Dati del Farmaco", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            OutlinedTextField(
                value = state.name,
                onValueChange = { viewModel.onNameChanged(it) },
                label = { Text("Nome Commerciale *") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = state.activeIngredient,
                onValueChange = { viewModel.onActiveIngredientChanged(it) },
                label = { Text("Principio Attivo (es. Paracetamolo)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Expiry Date Picker Field (java.time native)
            val today = remember { LocalDate.now() }
            val datePickerDialog = DatePickerDialog(
                context,
                { _, year, month, dayOfMonth ->
                    viewModel.onExpiryDateChanged(LocalDate.of(year, month + 1, dayOfMonth))
                },
                state.expiryDate?.year ?: today.year,
                (state.expiryDate?.monthValue ?: today.monthValue) - 1,
                state.expiryDate?.dayOfMonth ?: today.dayOfMonth
            )

            OutlinedTextField(
                value = state.expiryDate?.toString() ?: "",
                onValueChange = {},
                readOnly = true,
                label = { Text("Data di Scadenza") },
                supportingText = {
                    Text(stringResource(R.string.addedit_expiry_supporting))
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onScanExpiry) {
                            Icon(
                                Icons.Default.DocumentScanner,
                                contentDescription = stringResource(R.string.addedit_scan_expiry_cd)
                            )
                        }
                        IconButton(onClick = { datePickerDialog.show() }) {
                            Icon(Icons.Default.CalendarMonth, contentDescription = "Scegli Data")
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { datePickerDialog.show() }
            )

            // Period After Opening (PAO) Section
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.pao_section_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.pao_section_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (state.openedDate == null) {
                            FilledTonalButton(onClick = { viewModel.markOpenedToday() }) {
                                Text(stringResource(R.string.pao_mark_opened_today))
                            }
                        } else {
                            TextButton(onClick = { viewModel.clearOpenedState() }) {
                                Text(stringResource(R.string.pao_remove))
                            }
                        }
                    }

                    if (!state.paoRecalculationEnabled) {
                        Text(
                            text = stringResource(R.string.pao_disabled_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (state.openedDate != null) {
                        val openedPicker = DatePickerDialog(
                            context,
                            { _, year, month, dayOfMonth ->
                                viewModel.onOpenedDateChanged(LocalDate.of(year, month + 1, dayOfMonth))
                            },
                            state.openedDate!!.year,
                            state.openedDate!!.monthValue - 1,
                            state.openedDate!!.dayOfMonth
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.pao_opened_on, state.openedDate.toString()),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            TextButton(onClick = { openedPicker.show() }) {
                                Text(stringResource(R.string.pao_change_date))
                            }
                        }

                        if (state.paoRecalculationEnabled) {
                            Text(stringResource(R.string.pao_duration_label), style = MaterialTheme.typography.labelMedium)
                            val paoPresets = listOf(7, 15, 30, 60, 90, 180)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                paoPresets.forEach { days ->
                                    val label = if (days == 180) {
                                        stringResource(R.string.settings_pao_6_months)
                                    } else {
                                        stringResource(R.string.settings_pao_days_short, days)
                                    }
                                    FilterChip(
                                        selected = state.paoDays == days,
                                        onClick = { viewModel.onPaoDaysChanged(days) },
                                        label = { Text(label) }
                                    )
                                }
                            }

                            var customPaoText by remember(state.paoDays) {
                                mutableStateOf(
                                    state.paoDays?.takeIf { it !in paoPresets }?.toString() ?: ""
                                )
                            }
                            OutlinedTextField(
                                value = customPaoText,
                                onValueChange = { value ->
                                    if (value.all { it.isDigit() } && value.length <= 4) {
                                        customPaoText = value
                                        val parsed = value.toIntOrNull()
                                        if (parsed != null && parsed > 0) {
                                            viewModel.onPaoDaysChanged(parsed)
                                        }
                                    }
                                },
                                label = { Text(stringResource(R.string.pao_custom_duration_label)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        val effective = EffectiveExpiryCalculator.calculate(
                            packageExpiryDate = state.expiryDate,
                            openedDate = state.openedDate,
                            paoDays = state.paoDays,
                            recalculateOnOpen = state.paoRecalculationEnabled
                        )
                        effective.effectiveExpiryDate?.let { effDate ->
                            Text(
                                text = if (effective.isPaoDriven)
                                    stringResource(R.string.pao_effective_from_pao, effDate.toString())
                                else
                                    stringResource(R.string.pao_effective_from_package, effDate.toString()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Quantity stepper
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Quantità posseduta:", style = MaterialTheme.typography.bodyLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { viewModel.onQuantityChanged(state.quantity - 1) }) {
                        Icon(Icons.Default.Remove, contentDescription = null)
                    }
                    Text("${state.quantity}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { viewModel.onQuantityChanged(state.quantity + 1) }) {
                        Icon(Icons.Default.Add, contentDescription = null)
                    }
                }
            }

            OutlinedTextField(
                value = state.leafletUrl,
                onValueChange = { viewModel.onLeafletUrlChanged(it) },
                label = { Text("Link Bugiardino HTTPS (opzionale)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Attach Local Offline PDF Leaflet (validated %PDF-, <= 15 MB, FileProvider)
            val pdfPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    val result = LocalLeafletStorage(context).importPdfFromUri(context, uri)
                    result.onSuccess { storedFileName ->
                        viewModel.onLocalLeafletPdfAttached(storedFileName)
                    }.onFailure { err ->
                        viewModel.onLeafletImportError(err.message ?: "Errore importazione PDF")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) }
                ) {
                    Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        if (state.localLeafletPdfPath != null) "Sostituisci PDF Bugiardino"
                        else "Allega PDF Bugiardino (offline)"
                    )
                }
                if (state.localLeafletPdfPath != null) {
                    TextButton(onClick = { viewModel.onLocalLeafletPdfRemoved() }) {
                        Text("Rimuovi PDF")
                    }
                }
            }

            OutlinedTextField(
                value = state.notes,
                onValueChange = { viewModel.onNotesChanged(it) },
                label = { Text("Note personali (posologia, avvertenze)") },
                modifier = Modifier.fillMaxWidth()
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            // Daily Dosage Reminders Section
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Promemoria Assunzione Giornaliera", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Invia notifiche agli orari programmati", style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = state.isDosageActive,
                    onCheckedChange = { viewModel.onDosageActiveChanged(it) }
                )
            }

            if (state.isDosageActive) {
                // Mode switch: TIMES_PER_DAY vs EVERY_N_HOURS
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.dosageMode == DosageScheduleMode.TIMES_PER_DAY,
                        onClick = { viewModel.onDosageModeChanged(DosageScheduleMode.TIMES_PER_DAY) },
                        label = { Text("Orari fissi") }
                    )
                    FilterChip(
                        selected = state.dosageMode == DosageScheduleMode.EVERY_N_HOURS,
                        onClick = { viewModel.onDosageModeChanged(DosageScheduleMode.EVERY_N_HOURS) },
                        label = { Text("Ogni N ore") }
                    )
                }

                if (state.dosageMode == DosageScheduleMode.TIMES_PER_DAY) {
                    val timePickerDialog = TimePickerDialog(
                        context,
                        { _, hourOfDay, minute ->
                            val formattedTime = String.format("%02d:%02d", hourOfDay, minute)
                            viewModel.addDosageTime(formattedTime)
                        },
                        8, 0, true
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Orari configurati (${state.dosageTimes.size}):", style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { timePickerDialog.show() }) {
                            Icon(Icons.Default.AddAlarm, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Aggiungi Orario")
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (time in state.dosageTimes) {
                            InputChip(
                                selected = true,
                                onClick = { viewModel.removeDosageTime(time) },
                                label = { Text(time) },
                                trailingIcon = {
                                    Icon(Icons.Default.Close, contentDescription = "Rimuovi", modifier = Modifier.size(16.dp))
                                }
                            )
                        }
                    }
                } else {
                    Text("Intervallo tra dosi:", style = MaterialTheme.typography.bodyMedium)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(6, 8, 12, 24).forEach { hours ->
                            FilterChip(
                                selected = state.intervalHours == hours,
                                onClick = { viewModel.onIntervalHoursChanged(hours) },
                                label = { Text("Ogni ${hours}h") }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = state.intervalAnchorMode == IntervalAnchorMode.FIXED_SCHEDULE,
                            onClick = { viewModel.onIntervalAnchorModeChanged(IntervalAnchorMode.FIXED_SCHEDULE) },
                            label = { Text("Orario fisso") }
                        )
                        FilterChip(
                            selected = state.intervalAnchorMode == IntervalAnchorMode.FROM_LAST_INTAKE,
                            onClick = { viewModel.onIntervalAnchorModeChanged(IntervalAnchorMode.FROM_LAST_INTAKE) },
                            label = { Text("Dall'ultima assunzione") }
                        )
                    }
                }

                // Days of week selector
                Text("Giorni attivi:", style = MaterialTheme.typography.bodyMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val dayLabels = listOf(
                        DayOfWeek.MONDAY to "Lun",
                        DayOfWeek.TUESDAY to "Mar",
                        DayOfWeek.WEDNESDAY to "Mer",
                        DayOfWeek.THURSDAY to "Gio",
                        DayOfWeek.FRIDAY to "Ven",
                        DayOfWeek.SATURDAY to "Sab",
                        DayOfWeek.SUNDAY to "Dom"
                    )
                    dayLabels.forEach { (day, label) ->
                        val enabled = (state.daysOfWeekMask and DosageSchedule.dayBit(day)) != 0
                        FilterChip(
                            selected = enabled,
                            onClick = { viewModel.toggleDayOfWeek(day) },
                            label = { Text(label) }
                        )
                    }
                }

                // Optional End Date for finite therapy cycles (e.g. antibiotics)
                val endPicker = DatePickerDialog(
                    context,
                    { _, year, month, dayOfMonth ->
                        viewModel.onDosageEndDateChanged(LocalDate.of(year, month + 1, dayOfMonth))
                    },
                    state.dosageEndDate?.year ?: today.year,
                    (state.dosageEndDate?.monthValue ?: today.monthValue) - 1,
                    state.dosageEndDate?.dayOfMonth ?: today.dayOfMonth
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.dosageEndDate?.let { "Fine terapia: $it" } ?: "Durata: continuativa",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row {
                        if (state.dosageEndDate != null) {
                            TextButton(onClick = { viewModel.onDosageEndDateChanged(null) }) {
                                Text("Rimuovi")
                            }
                        }
                        TextButton(onClick = { endPicker.show() }) {
                            Text("Imposta fine")
                        }
                    }
                }

                OutlinedTextField(
                    value = state.dosagePersonLabel,
                    onValueChange = { viewModel.onDosagePersonLabelChanged(it) },
                    label = { Text("Persona / Profilo (opzionale, es. Io, Mamma)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Scala quantità automaticamente ad ogni assunzione",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = state.decrementQuantityOnTake,
                        onCheckedChange = { viewModel.onDecrementQuantityOnTakeChanged(it) }
                    )
                }

                OutlinedTextField(
                    value = state.dosageInstructions,
                    onValueChange = { viewModel.onDosageInstructionsChanged(it) },
                    label = { Text("Istruzioni dose (es. 1 compressa a stomaco pieno)") },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = { viewModel.save() },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isSaving
            ) {
                if (state.isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Text("Salva Farmaco", fontWeight = FontWeight.Bold)
                }
            }

            OutlinedButton(
                onClick = { viewModel.saveAndAddAnotherBox() },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isSaving
            ) {
                Icon(Icons.Default.LibraryAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("+ Salva e aggiungi altra confezione / lotto")
            }
        }
    }

    // Split Confirmation Dialog (quantity > 1 transitioning closed -> opened)
    if (state.showSplitConfirmDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissSplitDialog() },
            title = { Text(stringResource(R.string.pao_split_dialog_title, state.quantity)) },
            text = { Text(stringResource(R.string.pao_split_dialog_body, state.quantity)) },
            confirmButton = {
                Button(onClick = { viewModel.confirmSplitOpenSingleAndSave() }) {
                    Text(stringResource(R.string.pao_split_open_one))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { viewModel.confirmOpenAllAndSave() }) {
                        Text(stringResource(R.string.pao_split_open_all, state.quantity))
                    }
                    TextButton(onClick = { viewModel.dismissSplitDialog() }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            }
        )
    }

    // Error Dialog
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
