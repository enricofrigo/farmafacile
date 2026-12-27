package eu.frigo.farmafacile.presentation.screens.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import eu.frigo.farmafacile.data.local.LocalLeafletStorage
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.frigo.farmafacile.R
import eu.frigo.farmafacile.core.utils.ExpiryUrgencyLevel
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.presentation.components.CatalogStatusBanners
import eu.frigo.farmafacile.presentation.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListDetailScreen(
    viewModel: ListDetailViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToScanner: (String) -> Unit,
    onNavigateToAddManual: (String) -> Unit,
    onNavigateToEdit: (listId: String, medicineId: String) -> Unit,
    onNavigateToSettings: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingExternalSearch by remember { mutableStateOf<LeafletResolution.ExternalSearchConfirmation?>(null) }

    LaunchedEffect(state.recentlyDeletedMedicine) {
        val deleted = state.recentlyDeletedMedicine ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = "${deleted.name} eliminato",
            actionLabel = "Annulla",
            withDismissAction = true,
            duration = SnackbarDuration.Long
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoDeleteMedicine()
        } else {
            viewModel.clearRecentlyDeleted()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(state.list?.name ?: "Farmaci Posseduti", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = onNavigateToSettings, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.lists_settings))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End) {
                SmallFloatingActionButton(
                    onClick = { onNavigateToAddManual(viewModel.listId) },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Icon(Icons.Default.Edit, contentDescription = "Aggiungi Manualmente")
                }
                Spacer(modifier = Modifier.height(12.dp))
                ExtendedFloatingActionButton(
                    onClick = { onNavigateToScanner(viewModel.listId) },
                    icon = { Icon(Icons.Default.QrCodeScanner, contentDescription = null) },
                    text = { Text("Scansiona") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            CatalogStatusBanners(
                isCatalogNeverDownloaded = state.isCatalogNeverDownloaded,
                isCatalogBannerDismissed = state.isCatalogBannerDismissed,
                isCatalogOutdated = state.isCatalogOutdated,
                isCatalogSyncing = state.isCatalogSyncing,
                catalogSyncProgress = state.catalogSyncProgress,
                catalogSyncStageLabel = state.catalogSyncStageLabel,
                onDismissBanner = { viewModel.dismissCatalogBanner() },
                onSyncNow = { viewModel.syncCatalogNow() }
            )

            // Search Bar
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.onSearchQueryChanged(it) },
                placeholder = { Text("Cerca per nome, principio attivo o AIC...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onSearchQueryChanged("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Pulisci")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(12.dp)
            )

            // Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.activeFilter == FilterUrgency.ALL,
                    onClick = { viewModel.onFilterSelected(FilterUrgency.ALL) },
                    label = { Text("Tutti (${state.medicines.size})") }
                )
                FilterChip(
                    selected = state.activeFilter == FilterUrgency.CRITICAL_AND_EXPIRED,
                    onClick = { viewModel.onFilterSelected(FilterUrgency.CRITICAL_AND_EXPIRED) },
                    label = { Text("⚠️ Scaduti / <30gg") }
                )
                FilterChip(
                    selected = state.activeFilter == FilterUrgency.OPENED_PAO,
                    onClick = { viewModel.onFilterSelected(FilterUrgency.OPENED_PAO) },
                    label = {
                        val openedCount = state.medicines.count { it.medicine.openedDate != null }
                        Text("Aperti / PAO ($openedCount)")
                    }
                )
                FilterChip(
                    selected = state.activeFilter == FilterUrgency.WARNING_30_90,
                    onClick = { viewModel.onFilterSelected(FilterUrgency.WARNING_30_90) },
                    label = { Text("⏳ 30-90 giorni") }
                )
                FilterChip(
                    selected = state.activeFilter == FilterUrgency.GOOD_OVER_90,
                    onClick = { viewModel.onFilterSelected(FilterUrgency.GOOD_OVER_90) },
                    label = { Text("✅ Buono (>90gg)") }
                )
            }

            if (state.filteredMedicines.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (state.medicines.isEmpty())
                            "Nessun farmaco in questa lista.\nUsa il pulsante Scansiona per iniziare."
                        else "Nessun farmaco corrisponde ai filtri impostati.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.filteredMedicines, key = { it.medicine.id }) { item ->
                        MedicineCard(
                            item = item,
                            paoRecalculationEnabled = state.paoRecalculationEnabled,
                            onEdit = { onNavigateToEdit(viewModel.listId, item.medicine.id) },
                            onDelete = { viewModel.deleteMedicine(item.medicine) },
                            onQuantityChange = { delta -> viewModel.updateQuantity(item.medicine, delta) },
                            onMarkOpenedToday = { viewModel.markOpenedToday(item.medicine) },
                            onOpenLeaflet = {
                                when (val res = viewModel.resolveLeaflet(item.medicine)) {
                                    is LeafletResolution.LocalPdf -> {
                                        val pdfFile = LocalLeafletStorage(context).resolveFile(res.fileName)
                                        if (pdfFile != null) {
                                            val contentUri = FileProvider.getUriForFile(
                                                context,
                                                "${context.packageName}.fileprovider",
                                                pdfFile
                                            )
                                            val pdfIntent = Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(contentUri, "application/pdf")
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            runCatching { context.startActivity(pdfIntent) }
                                        } else {
                                            Toast.makeText(context, "PDF locale non trovato", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    is LeafletResolution.DirectHttps -> {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(res.url))) }
                                    }
                                    is LeafletResolution.AifaPortal -> {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        clipboard?.setPrimaryClip(ClipData.newPlainText("AIC", res.aicToCopy))
                                        Toast.makeText(
                                            context,
                                            "Codice AIC ${res.aicToCopy} copiato negli appunti per la ricerca su AIFA",
                                            Toast.LENGTH_LONG
                                        ).show()
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(res.url))) }
                                    }
                                    is LeafletResolution.ExternalSearchConfirmation -> {
                                        pendingExternalSearch = res
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    state.pendingOpenMedicine?.let { target ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissOpenDialog() },
            title = { Text(stringResource(R.string.pao_split_dialog_title, target.quantity)) },
            text = { Text(stringResource(R.string.pao_split_dialog_body, target.quantity)) },
            confirmButton = {
                Button(onClick = { viewModel.openSingleBoxToday(target) }) {
                    Text(stringResource(R.string.pao_split_open_one))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { viewModel.markAllOpenedToday(target) }) {
                        Text(stringResource(R.string.pao_split_open_all, target.quantity))
                    }
                    TextButton(onClick = { viewModel.dismissOpenDialog() }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            }
        )
    }

    pendingExternalSearch?.let { confirmation ->
        AlertDialog(
            onDismissRequest = { pendingExternalSearch = null },
            title = { Text("Ricerca esterna") },
            text = {
                Text(
                    "Non è disponibile un link diretto AIFA per \"${confirmation.medicineName}\". " +
                        "Vuoi cercarne il foglio illustrativo su un motore di ricerca esterno? " +
                        "Il nome del prodotto verrà inviato al motore di ricerca."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val url = confirmation.url
                        pendingExternalSearch = null
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    }
                ) {
                    Text("Cerca")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalSearch = null }) {
                    Text("Annulla")
                }
            }
        )
    }

    state.errorMessage?.let { err ->
        AlertDialog(
            onDismissRequest = { viewModel.clearError() },
            title = { Text(stringResource(R.string.title_error)) },
            text = { Text(err) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearError() }) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        )
    }
}

@Composable
fun MedicineCard(
    item: MedicineItemUi,
    paoRecalculationEnabled: Boolean = true,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onQuantityChange: (Int) -> Unit,
    onMarkOpenedToday: () -> Unit,
    onOpenLeaflet: () -> Unit
) {
    val medicine = item.medicine
    val status = item.expiryStatus
    val effectiveDate = item.effectiveExpiry.effectiveExpiryDate
    val isPaoDriven = item.effectiveExpiry.isPaoDriven
    val isOutOfStock = medicine.quantity == 0

    val paoPrefix = if (isPaoDriven) "PAO • " else ""
    val extendedColors = FarmaFacileThemeTokens.extendedColors
    val (badgeBgColor, badgeTextColor, badgeLabel) = if (isOutOfStock) {
        Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "TERMINATO"
        )
    } else {
        when (status.level) {
            ExpiryUrgencyLevel.EXPIRED -> Triple(extendedColors.expiredContainer, extendedColors.expiredText, "${paoPrefix}SCADUTO")
            ExpiryUrgencyLevel.CRITICAL -> Triple(extendedColors.criticalContainer, extendedColors.criticalText, "${paoPrefix}Scade tra ${status.daysRemaining} gg")
            ExpiryUrgencyLevel.WARNING -> Triple(extendedColors.warningContainer, extendedColors.warningText, "${paoPrefix}Scade tra ${status.daysRemaining} gg")
            ExpiryUrgencyLevel.GOOD -> Triple(extendedColors.goodContainer, extendedColors.goodText, "${paoPrefix}Scade: ${effectiveDate ?: "N/D"}")
            ExpiryUrgencyLevel.UNKNOWN -> Triple(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant, "Scadenza non impostata")
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onEdit() },
        elevation = CardDefaults.cardElevation(defaultElevation = if (isOutOfStock) 0.dp else 2.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isOutOfStock) {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = medicine.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    medicine.activeIngredient?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Expiry Badge
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeBgColor
                ) {
                    Text(
                        text = badgeLabel,
                        color = badgeTextColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Extra Info (AIC, Lot, Serial, Manual flag)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                medicine.aic?.let {
                    Text(
                        text = "AIC: $it",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                medicine.lotNumber?.let {
                    Text(
                        text = "Lotto: $it",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (medicine.isManualEntry) {
                    Text(
                        text = "✏️ Inserimento manuale",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            // PAO info or quick open action
            if (medicine.openedDate != null) {
                Spacer(modifier = Modifier.height(4.dp))
                val paoExpiry = item.effectiveExpiry.paoExpiryDate
                Text(
                    text = buildString {
                        append("Aperto il ${medicine.openedDate}")
                        medicine.paoDays?.let { append(" • PAO ${it}gg") }
                        paoExpiry?.let { append(" (scad. PAO: $it)") }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    fontWeight = FontWeight.Medium
                )
            } else if (!isOutOfStock) {
                Spacer(modifier = Modifier.height(2.dp))
                TextButton(
                    onClick = onMarkOpenedToday,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (paoRecalculationEnabled) {
                            stringResource(R.string.pao_mark_opened_today_pao)
                        } else {
                            stringResource(R.string.pao_mark_opened_today_short)
                        },
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            // Dosage info if configured
            medicine.dosageSchedule?.let { schedule ->
                if (schedule.isActive) {
                    val summary = when (schedule.effectiveMode) {
                        eu.frigo.farmafacile.domain.model.DosageScheduleMode.EVERY_N_HOURS ->
                            schedule.intervalHours?.let { "Ogni ${it}h" }
                        eu.frigo.farmafacile.domain.model.DosageScheduleMode.TIMES_PER_DAY ->
                            schedule.times.takeIf { it.isNotEmpty() }?.joinToString(", ")
                    }
                    if (!summary.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        val personPrefix = schedule.personLabel?.takeIf { it.isNotBlank() }?.let { "[$it] " } ?: ""
                        Text(
                            text = "Dosi: $personPrefix$summary" +
                                if (!schedule.instructions.isNullOrBlank()) " (${schedule.instructions})" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)

            // Action Row (Leaflet, Quantity stepper, Delete)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Bugiardino Button
                OutlinedButton(
                    onClick = onOpenLeaflet,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Bugiardino", style = MaterialTheme.typography.labelMedium)
                }

                // Quantity Controls (48dp touch targets for accessibility)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { onQuantityChange(-1) },
                        enabled = medicine.quantity > 0,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "Diminuisci")
                    }
                    Text(
                        text = "${medicine.quantity}",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    IconButton(
                        onClick = { onQuantityChange(1) },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Aumenta")
                    }
                }

                // Dosage Reminder Quick Button (Add / Edit)
                val hasActiveReminder = medicine.dosageSchedule?.isActive == true
                IconButton(onClick = onEdit, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = if (hasActiveReminder) Icons.Default.NotificationsActive else Icons.Default.AlarmAdd,
                        contentDescription = stringResource(
                            if (hasActiveReminder) R.string.detail_reminder_edit else R.string.detail_reminder_add
                        ),
                        tint = if (hasActiveReminder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Delete Button
                IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = stringResource(R.string.action_delete), tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
