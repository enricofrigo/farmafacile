package eu.frigo.farmafacile.presentation.screens.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.frigo.farmafacile.R
import eu.frigo.farmafacile.domain.model.MedicineList
import eu.frigo.farmafacile.presentation.components.CatalogStatusBanners
import eu.frigo.farmafacile.presentation.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListsScreen(
    viewModel: ListsViewModel,
    onListSelected: (String) -> Unit,
    onNavigateToDosage: () -> Unit,
    onNavigateToSettings: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.lists_title), fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = onNavigateToDosage) {
                        Icon(Icons.Default.Medication, contentDescription = stringResource(R.string.lists_today_doses))
                    }
                    IconButton(onClick = onNavigateToSettings) {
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
            FloatingActionButton(
                onClick = { viewModel.openCreateDialog() },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Icon(Icons.Default.Add, contentDescription = "Nuova Lista")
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

            if (state.isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else if (state.lists.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(stringResource(R.string.lists_empty))
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(state.lists, key = { it.list.id }) { item ->
                        ListCard(
                            item = item,
                            isDefault = item.list.id == state.defaultListId,
                            onClick = { onListSelected(item.list.id) },
                            onToggleDefault = { viewModel.toggleDefaultList(item.list.id) },
                            onDelete = { viewModel.requestDeleteList(item.list) }
                        )
                    }
                }
            }
        }
    }

    // Create List Dialog
    if (state.showCreateDialog) {
        CreateListDialog(
            onDismiss = { viewModel.closeCreateDialog() },
            onConfirm = { name, desc -> viewModel.createList(name, desc) }
        )
    }

    // Confirm Delete List Dialog
    state.listPendingDeletion?.let { listToDelete ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissDeleteListDialog() },
            icon = {
                Icon(
                    Icons.Default.DeleteForever,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text("Eliminare la lista \"${listToDelete.name}\"?") },
            text = {
                Text(
                    "Tutti i farmaci e i promemoria associati a questa lista verranno eliminati in modo definitivo."
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.confirmDeleteList() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Elimina")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissDeleteListDialog() }) {
                    Text("Annulla")
                }
            }
        )
    }

    // Error Dialog
    state.errorMessage?.let { error ->
        AlertDialog(
            onDismissRequest = { viewModel.clearError() },
            title = { Text("Errore") },
            text = { Text(error) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearError() }) {
                    Text("OK")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ListCard(
    item: ListWithStats,
    isDefault: Boolean = false,
    onClick: () -> Unit,
    onToggleDefault: () -> Unit = {},
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.Inventory2,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = item.list.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (isDefault) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = stringResource(R.string.lists_default_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                item.list.description?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.lists_products_count, item.totalCount),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    if (item.expiredCount > 0) {
                        Text(
                            text = stringResource(R.string.lists_expired_count, item.expiredCount),
                            style = MaterialTheme.typography.bodyMedium,
                            color = FarmaFacileThemeTokens.extendedColors.expiredText,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (item.criticalCount > 0) {
                        Text(
                            text = stringResource(R.string.lists_expiring_count, item.criticalCount),
                            style = MaterialTheme.typography.bodyMedium,
                            color = FarmaFacileThemeTokens.extendedColors.criticalText,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            IconButton(onClick = onToggleDefault, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = if (isDefault) Icons.Default.Star else Icons.Default.StarOutline,
                    contentDescription = stringResource(
                        if (isDefault) R.string.lists_unset_default else R.string.lists_set_default
                    ),
                    tint = if (isDefault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.DeleteOutline, contentDescription = stringResource(R.string.lists_delete_list), tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
fun CreateListDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, desc: String?) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuova Lista") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome lista (es. Casa, Viaggio)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Descrizione opzionale") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, description) },
                enabled = name.isNotBlank()
            ) {
                Text("Crea")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annulla")
            }
        }
    )
}

