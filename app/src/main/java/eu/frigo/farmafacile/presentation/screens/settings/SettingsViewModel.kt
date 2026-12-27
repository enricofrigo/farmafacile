package eu.frigo.farmafacile.presentation.screens.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.frigo.farmafacile.data.backup.BackupManager
import eu.frigo.farmafacile.domain.model.SyncProgress
import eu.frigo.farmafacile.domain.model.ThemeMode
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.scheduler.CatalogSyncScheduler
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val lastUpdatedTimestamp: Long? = null,
    val aifaCatalogVersion: String? = null,
    val totalCatalogCount: Int = 0,
    val isCatalogOutdated: Boolean = false,
    val isSyncing: Boolean = false,
    val aifaProgress: SyncProgress? = null,
    // Medical Devices
    val devicesLastUpdatedTimestamp: Long? = null,
    val devicesCatalogVersion: String? = null,
    val totalDevicesCount: Int = 0,
    val isSyncingDevices: Boolean = false,
    val devicesProgress: SyncProgress? = null,
    // Opt-in periodic catalog sync
    val isCatalogAutoSyncEnabled: Boolean = false,
    // Appearance
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColorEnabled: Boolean = true,
    // Notifications
    val expiryReminderDays: Int = 30,
    // PAO (Period After Opening)
    val paoRecalculationEnabled: Boolean = true,
    val defaultPaoDays: Int = SettingsRepository.DEFAULT_PAO_DAYS,
    // Local JSON Backup & Restore
    val isBackupInProgress: Boolean = false,
    val message: String? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val aifaCatalogRepository: AifaCatalogRepository,
    private val medicalDeviceRepository: MedicalDeviceRepository,
    private val settingsRepository: SettingsRepository,
    private val reminderScheduler: ReminderScheduler,
    private val catalogSyncScheduler: CatalogSyncScheduler,
    private val backupManager: BackupManager
) : ViewModel() {

    private val _isSyncing = MutableStateFlow(false)
    private val _aifaProgress = MutableStateFlow<SyncProgress?>(null)
    private val _isSyncingDevices = MutableStateFlow(false)
    private val _devicesProgress = MutableStateFlow<SyncProgress?>(null)
    private val _isBackupInProgress = MutableStateFlow(false)
    private val _message = MutableStateFlow<String?>(null)
    private val _errorMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        aifaCatalogRepository.getCatalogLastUpdatedTimestamp(),
        aifaCatalogRepository.getCatalogVersion(),
        aifaCatalogRepository.getCatalogTotalCount(),
        medicalDeviceRepository.getDevicesLastUpdatedTimestamp(),
        medicalDeviceRepository.getDevicesVersion(),
        medicalDeviceRepository.getDevicesTotalCount(),
        settingsRepository.getExpiryReminderDays(),
        settingsRepository.isCatalogAutoSyncEnabled(),
        settingsRepository.getThemeMode(),
        settingsRepository.isDynamicColorEnabled(),
        settingsRepository.isPaoRecalculationEnabled(),
        settingsRepository.getDefaultPaoDays(),
        _isSyncing,
        _aifaProgress,
        _isSyncingDevices,
        _devicesProgress,
        _isBackupInProgress,
        _message,
        _errorMessage
    ) { params ->
        val lastUpdated = params[0] as? Long
        val aifaVersion = params[1] as? String
        val count = params[2] as Int
        val devLastUpdated = params[3] as? Long
        val devVersion = params[4] as? String
        val devCount = params[5] as Int
        val expiryDays = params[6] as Int
        val autoSyncEnabled = params[7] as Boolean
        val themeMode = params[8] as ThemeMode
        val dynamicColor = params[9] as Boolean
        val paoEnabled = params[10] as Boolean
        val defaultPaoDays = params[11] as Int
        val syncing = params[12] as Boolean
        val aifaProg = params[13] as? SyncProgress
        val syncingDev = params[14] as Boolean
        val devProg = params[15] as? SyncProgress
        val backupInProgress = params[16] as Boolean
        val msg = params[17] as? String
        val error = params[18] as? String

        val isOutdated = lastUpdated != null && (System.currentTimeMillis() - lastUpdated > 100L * 24 * 60 * 60 * 1000)

        SettingsUiState(
            lastUpdatedTimestamp = lastUpdated,
            aifaCatalogVersion = aifaVersion,
            totalCatalogCount = count,
            isCatalogOutdated = isOutdated,
            isSyncing = syncing,
            aifaProgress = aifaProg,
            devicesLastUpdatedTimestamp = devLastUpdated,
            devicesCatalogVersion = devVersion,
            totalDevicesCount = devCount,
            isSyncingDevices = syncingDev,
            devicesProgress = devProg,
            isCatalogAutoSyncEnabled = autoSyncEnabled,
            themeMode = themeMode,
            dynamicColorEnabled = dynamicColor,
            expiryReminderDays = expiryDays,
            paoRecalculationEnabled = paoEnabled,
            defaultPaoDays = defaultPaoDays,
            isBackupInProgress = backupInProgress,
            message = msg,
            errorMessage = error
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsUiState())

    fun syncAifaCatalogNow() {
        viewModelScope.launch {
            _isSyncing.value = true
            _aifaProgress.value = null
            _message.value = null
            _errorMessage.value = null

            val result = aifaCatalogRepository.syncCatalog { progress ->
                _aifaProgress.value = progress
            }

            _isSyncing.value = false
            _aifaProgress.value = null
            if (result.isSuccess) {
                _message.value = "Catalogo AIFA aggiornato con successo! (${result.getOrDefault(0)} confezioni caricate)"
            } else {
                _errorMessage.value = "Errore durante l'aggiornamento AIFA: ${result.exceptionOrNull()?.message}"
            }
        }
    }

    fun syncMedicalDevicesNow() {
        viewModelScope.launch {
            _isSyncingDevices.value = true
            _devicesProgress.value = null
            _message.value = null
            _errorMessage.value = null

            val result = medicalDeviceRepository.syncMedicalDevices { progress ->
                _devicesProgress.value = progress
            }

            _isSyncingDevices.value = false
            _devicesProgress.value = null
            if (result.isSuccess) {
                _message.value = "Catalogo Dispositivi Medici aggiornato con successo! (${result.getOrDefault(0)} dispositivi importati)"
            } else {
                _errorMessage.value = "Errore durante l'aggiornamento Dispositivi Medici: ${result.exceptionOrNull()?.message}"
            }
        }
    }

    fun setCatalogAutoSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setCatalogAutoSyncEnabled(enabled)
            if (enabled) {
                catalogSyncScheduler.scheduleQuarterlySync()
            } else {
                catalogSyncScheduler.cancelQuarterlySync()
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            settingsRepository.setThemeMode(mode)
        }
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDynamicColorEnabled(enabled)
        }
    }

    fun setExpiryDays(days: Int) {
        viewModelScope.launch {
            settingsRepository.setExpiryReminderDays(days)
            reminderScheduler.reconcileAll()
        }
    }

    fun setPaoRecalculationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setPaoRecalculationEnabled(enabled)
            reminderScheduler.reconcileAll()
        }
    }

    fun setDefaultPaoDays(days: Int) {
        if (days <= 0) return
        viewModelScope.launch {
            settingsRepository.setDefaultPaoDays(days)
        }
    }

    fun exportBackup(uri: Uri) {
        viewModelScope.launch {
            _isBackupInProgress.value = true
            _message.value = null
            _errorMessage.value = null

            val result = backupManager.exportToUri(uri)
            _isBackupInProgress.value = false
            result.onSuccess { summary ->
                _message.value = "Backup salvato (${summary.listCount} liste, ${summary.medicineCount} prodotti, ${summary.doseLogCount} dosi)."
            }.onFailure { err ->
                _errorMessage.value = "Errore durante l'esportazione del backup: ${err.localizedMessage ?: "errore sconosciuto"}"
            }
        }
    }

    fun importBackup(uri: Uri) {
        viewModelScope.launch {
            _isBackupInProgress.value = true
            _message.value = null
            _errorMessage.value = null

            val result = backupManager.importFromUri(uri)
            _isBackupInProgress.value = false
            result.onSuccess { summary ->
                _message.value = "Backup ripristinato (${summary.listCount} liste, ${summary.medicineCount} prodotti, ${summary.doseLogCount} dosi)."
            }.onFailure { err ->
                _errorMessage.value = "Errore durante il ripristino del backup: ${err.localizedMessage ?: "file non valido"}"
            }
        }
    }

    fun clearFeedback() {
        _message.value = null
        _errorMessage.value = null
    }
}
