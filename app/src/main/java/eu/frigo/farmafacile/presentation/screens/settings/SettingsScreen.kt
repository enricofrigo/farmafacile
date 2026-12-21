package eu.frigo.farmafacile.presentation.screens.settings

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.frigo.farmafacile.data.backup.BackupManager
import eu.frigo.farmafacile.domain.model.SyncProgress
import eu.frigo.farmafacile.presentation.theme.ExpiryWarningAmber
import eu.frigo.farmafacile.presentation.theme.ExpiryWarningAmberContainer
import eu.frigo.farmafacile.presentation.theme.ExpiryWarningAmberText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasNotificationPermission by remember {
        mutableStateOf(isNotificationPermissionGranted(context))
    }
    var canScheduleExactAlarms by remember {
        mutableStateOf(isExactAlarmPermissionGranted(context))
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportBackup(uri)
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importBackup(uri)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotificationPermission = isNotificationPermissionGranted(context)
                canScheduleExactAlarms = isExactAlarmPermissionGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val dateFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
        .withZone(ZoneId.systemDefault())

    val lastUpdatedText = state.lastUpdatedTimestamp?.let {
        dateFormatter.format(Instant.ofEpochMilli(it))
    } ?: "Mai sincronizzato"

    val devicesLastUpdatedText = state.devicesLastUpdatedTimestamp?.let {
        dateFormatter.format(Instant.ofEpochMilli(it))
    } ?: "Mai sincronizzato"

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Impostazioni", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. AIFA Database Section
            Text("Catalogo Farmaci AIFA", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Ultimo aggiornamento AIFA:", style = MaterialTheme.typography.bodyMedium)
                            Text(lastUpdatedText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
                        }
                        Text("${state.totalCatalogCount} record", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }

                    if (state.isCatalogOutdated) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = ExpiryWarningAmberContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = ExpiryWarningAmber)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Catalogo AIFA più vecchio di 45 giorni.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ExpiryWarningAmber,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    if (state.isSyncing) {
                        SyncProgressIndicator(
                            progress = state.aifaProgress,
                            defaultMessage = "Preparazione download AIFA..."
                        )
                    } else {
                        Button(
                            onClick = { viewModel.syncAifaCatalogNow() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Aggiorna Catalogo AIFA Ora")
                        }
                    }
                }
            }

            HorizontalDivider()

            // 2. Medical Devices Section (Ministero della Salute)
            Text("Dispositivi Medici (Ministero della Salute)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Ultimo aggiornamento Dispositivi:", style = MaterialTheme.typography.bodyMedium)
                            Text(devicesLastUpdatedText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
                        }
                        Text("${state.totalDevicesCount} dispositivi", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    if (state.isSyncingDevices) {
                        SyncProgressIndicator(
                            progress = state.devicesProgress,
                            defaultMessage = "Preparazione download dispositivi medici..."
                        )
                    } else {
                        Button(
                            onClick = { viewModel.syncMedicalDevicesNow() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.MedicalServices, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Aggiorna Catalogo Dispositivi Medici")
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            "Aggiornamento mensile automatico (Wi-Fi)",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            "Disattivato per default: attiva solo se desideri aggiornare periodicamente i cataloghi AIFA e RDM in background.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.isCatalogAutoSyncEnabled,
                        onCheckedChange = { viewModel.setCatalogAutoSyncEnabled(it) }
                    )
                }
            }

            HorizontalDivider()

            // 3. Expiry Notifications Section
            Text("Notifiche Scadenza", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "Anticipo notifica prima della data di scadenza:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(7, 15, 30).forEach { days ->
                            FilterChip(
                                selected = state.expiryReminderDays == days,
                                onClick = { viewModel.setExpiryDays(days) },
                                label = { Text("$days giorni prima") }
                            )
                        }
                    }

                    if (!hasNotificationPermission) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = ExpiryWarningAmberContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    "Notifiche disabilitate",
                                    fontWeight = FontWeight.Bold,
                                    color = ExpiryWarningAmberText
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    "Abilita il permesso notifiche nelle impostazioni di sistema per ricevere avvisi di scadenza e dosi.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ExpiryWarningAmberText
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                TextButton(onClick = { openNotificationSettings(context) }) {
                                    Text("Apri Impostazioni Notifiche", color = ExpiryWarningAmberText, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    if (!canScheduleExactAlarms) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = ExpiryWarningAmberContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    "Sveglie esatte non consentite",
                                    fontWeight = FontWeight.Bold,
                                    color = ExpiryWarningAmberText
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    "Senza questo permesso i promemoria delle dosi potrebbero subire ritardi in modalità risparmio energetico.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ExpiryWarningAmberText
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                TextButton(onClick = { openExactAlarmSettings(context) }) {
                                    Text("Consenti Sveglie Esatte", color = ExpiryWarningAmberText, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            // 4. Local JSON Backup & Restore (SAF)
            Text("Backup e Ripristino Locale", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Esporta o ripristina liste, prodotti, PAO, posologie e storico dosi in un file JSON locale. I cataloghi pubblici AIFA/RDM non vengono inclusi.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (state.isBackupInProgress) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        Button(
                            onClick = { exportBackupLauncher.launch(BackupManager.DEFAULT_BACKUP_FILENAME) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Esporta Backup JSON")
                        }
                        OutlinedButton(
                            onClick = { importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Ripristina da Backup JSON")
                        }
                    }
                }
            }
        }
    }

    // Success / Error Feedback Dialog
    state.message?.let { msg ->
        AlertDialog(
            onDismissRequest = { viewModel.clearFeedback() },
            title = { Text("Operazione Completata") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearFeedback() }) {
                    Text("OK")
                }
            }
        )
    }

    state.errorMessage?.let { err ->
        AlertDialog(
            onDismissRequest = { viewModel.clearFeedback() },
            title = { Text("Errore") },
            text = { Text(err) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearFeedback() }) {
                    Text("OK")
                }
            }
        )
    }
}

@Composable
fun SyncProgressIndicator(
    progress: SyncProgress?,
    defaultMessage: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when (progress) {
            is SyncProgress.Downloading -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "📥 Download in corso (${progress.downloadedMb} / ${progress.totalMb} MB)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "${progress.percentageInt}%",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                LinearProgressIndicator(
                    progress = { progress.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                    trackColor = MaterialTheme.colorScheme.primaryContainer,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            is SyncProgress.Importing -> {
                val fraction = progress.progressFraction
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "⚙️ Caricamento nel database: ${progress.formattedImportedCount} record",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    progress.percentageInt?.let { pct ->
                        Text(
                            text = "$pct%",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp),
                        trackColor = MaterialTheme.colorScheme.primaryContainer,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp),
                        trackColor = MaterialTheme.colorScheme.primaryContainer,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            null -> {
                Text(
                    text = defaultMessage,
                    style = MaterialTheme.typography.bodyMedium
                )
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                    trackColor = MaterialTheme.colorScheme.primaryContainer,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

private fun isNotificationPermissionGranted(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

private fun isExactAlarmPermissionGranted(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.canScheduleExactAlarms()
    } else {
        true
    }
}

private fun openNotificationSettings(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
    }
    runCatching { context.startActivity(intent) }
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
        runCatching { context.startActivity(intent) }
    }
}
