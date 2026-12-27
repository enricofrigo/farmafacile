package eu.frigo.farmafacile.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.frigo.farmafacile.R
import eu.frigo.farmafacile.domain.model.SyncProgress
import eu.frigo.farmafacile.presentation.theme.ExpiryWarningAmber
import eu.frigo.farmafacile.presentation.theme.ExpiryWarningAmberContainer
import eu.frigo.farmafacile.presentation.theme.ExpiryWarningAmberText

/**
 * Shared opt-in download prompt and outdated-catalog / live-sync warning banner,
 * displayed consistently on both ListsScreen and ListDetailScreen.
 */
@Composable
fun CatalogStatusBanners(
    isCatalogNeverDownloaded: Boolean,
    isCatalogBannerDismissed: Boolean,
    isCatalogOutdated: Boolean,
    isCatalogSyncing: Boolean,
    catalogSyncProgress: SyncProgress?,
    catalogSyncStageLabel: String,
    onDismissBanner: () -> Unit,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        // 1. Opt-in first-launch banner (never auto-downloads without user consent)
        if (isCatalogNeverDownloaded && !isCatalogBannerDismissed && !isCatalogSyncing) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.CloudDownload,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.lists_banner_optin_title),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = stringResource(R.string.lists_banner_optin_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onDismissBanner) {
                            Text(stringResource(R.string.action_dismiss))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(onClick = onSyncNow) {
                            Text(stringResource(R.string.lists_banner_download_now))
                        }
                    }
                }
            }
        }

        // 2. Outdated Catalog Warning & Live Sync Progress Card
        if (isCatalogOutdated || isCatalogSyncing) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(containerColor = ExpiryWarningAmberContainer)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = ExpiryWarningAmber,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isCatalogSyncing) {
                                    stringResource(R.string.catalog_banner_syncing_title)
                                } else {
                                    stringResource(R.string.catalog_banner_outdated_title)
                                },
                                fontWeight = FontWeight.Bold,
                                color = ExpiryWarningAmberText
                            )
                            Text(
                                text = if (isCatalogSyncing) {
                                    stringResource(R.string.catalog_banner_syncing_stage, catalogSyncStageLabel)
                                } else {
                                    stringResource(R.string.catalog_banner_outdated_desc)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = ExpiryWarningAmberText
                            )
                        }
                        if (!isCatalogSyncing) {
                            TextButton(onClick = onSyncNow) {
                                Text(
                                    text = stringResource(R.string.catalog_banner_update_action),
                                    fontWeight = FontWeight.Bold,
                                    color = ExpiryWarningAmberText
                                )
                            }
                        }
                    }

                    if (isCatalogSyncing) {
                        Spacer(modifier = Modifier.height(12.dp))
                        when (val prog = catalogSyncProgress) {
                            is SyncProgress.Downloading -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "📥 Download: ${prog.downloadedMb} / ${prog.totalMb} MB",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = ExpiryWarningAmberText
                                    )
                                    Text(
                                        text = "${prog.percentageInt}%",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = ExpiryWarningAmberText
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                LinearProgressIndicator(
                                    progress = { prog.progressFraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp),
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            }

                            is SyncProgress.Verifying -> {
                                Text(
                                    text = stringResource(R.string.settings_catalog_verifying),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = ExpiryWarningAmberText
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp),
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            }

                            is SyncProgress.Importing -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "⚙️ ${prog.formattedImportedCount} record",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = ExpiryWarningAmberText
                                    )
                                    prog.percentageInt?.let { pct ->
                                        Text(
                                            text = "$pct%",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold,
                                            color = ExpiryWarningAmberText
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                val frac = prog.progressFraction
                                if (frac != null) {
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp),
                                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp),
                                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                                    )
                                }
                            }

                            null -> {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp),
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
