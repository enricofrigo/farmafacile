package eu.frigo.farmafacile.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.frigo.farmafacile.domain.model.ThemeMode
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private const val SETTINGS_PREFS_NAME = "farmafacile_settings"

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = SETTINGS_PREFS_NAME,
    produceMigrations = { context ->
        listOf(SharedPreferencesMigration(context, SETTINGS_PREFS_NAME))
    }
)

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context
) : SettingsRepository {

    private val dataStore: DataStore<Preferences>
        get() = context.settingsDataStore

    companion object {
        private const val DEFAULT_EXPIRY_DAYS = 30
        private val KEY_EXPIRY_DAYS = intPreferencesKey("key_expiry_reminder_days")
        private val KEY_DEFAULT_LIST_INITIALIZED = booleanPreferencesKey("key_default_list_initialized")
        private val KEY_CATALOG_AUTO_SYNC_ENABLED = booleanPreferencesKey("key_catalog_auto_sync_enabled")
        private val KEY_CATALOG_BANNER_DISMISSED = booleanPreferencesKey("key_catalog_banner_dismissed")
        private val KEY_DEFAULT_LIST_ID = stringPreferencesKey("key_default_list_id")
        private val KEY_THEME_MODE = stringPreferencesKey("key_theme_mode")
        private val KEY_DYNAMIC_COLOR = booleanPreferencesKey("key_dynamic_color")
        private val KEY_PAO_RECALCULATION_ENABLED = booleanPreferencesKey("key_pao_recalculation_enabled")
        private val KEY_DEFAULT_PAO_DAYS = intPreferencesKey("key_default_pao_days")
    }

    override fun getExpiryReminderDays(): Flow<Int> = dataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs -> prefs[KEY_EXPIRY_DAYS] ?: DEFAULT_EXPIRY_DAYS }

    override suspend fun setExpiryReminderDays(days: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_EXPIRY_DAYS] = days
        }
    }

    override fun hasInitializedDefaultList(): Flow<Boolean> = dataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs -> prefs[KEY_DEFAULT_LIST_INITIALIZED] ?: false }

    override suspend fun setDefaultListInitialized(initialized: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_DEFAULT_LIST_INITIALIZED] = initialized
        }
    }

    override fun isCatalogAutoSyncEnabled(): Flow<Boolean> = dataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs -> prefs[KEY_CATALOG_AUTO_SYNC_ENABLED] ?: false }

    override suspend fun setCatalogAutoSyncEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_CATALOG_AUTO_SYNC_ENABLED] = enabled
        }
    }

    override fun isCatalogBannerDismissed(): Flow<Boolean> = dataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs -> prefs[KEY_CATALOG_BANNER_DISMISSED] ?: false }

    override suspend fun setCatalogBannerDismissed(dismissed: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_CATALOG_BANNER_DISMISSED] = dismissed
        }
    }

    override fun getDefaultListId(): Flow<String?> = dataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs -> prefs[KEY_DEFAULT_LIST_ID] }

    override suspend fun setDefaultListId(listId: String?) {
        dataStore.edit { prefs ->
            if (listId.isNullOrBlank()) {
                prefs.remove(KEY_DEFAULT_LIST_ID)
            } else {
                prefs[KEY_DEFAULT_LIST_ID] = listId
            }
        }
    }

    override fun getThemeMode(): Flow<ThemeMode> = dataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs ->
            prefs[KEY_THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM
        }

    override suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    override fun isDynamicColorEnabled(): Flow<Boolean> = dataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs -> prefs[KEY_DYNAMIC_COLOR] ?: true }

    override suspend fun setDynamicColorEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_DYNAMIC_COLOR] = enabled
        }
    }

    override fun isPaoRecalculationEnabled(): Flow<Boolean> = dataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs -> prefs[KEY_PAO_RECALCULATION_ENABLED] ?: true }

    override suspend fun setPaoRecalculationEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_PAO_RECALCULATION_ENABLED] = enabled
        }
    }

    override fun getDefaultPaoDays(): Flow<Int> = dataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs ->
            val stored = prefs[KEY_DEFAULT_PAO_DAYS]
            if (stored != null && stored > 0) stored else SettingsRepository.DEFAULT_PAO_DAYS
        }

    override suspend fun setDefaultPaoDays(days: Int) {
        val sanitized = days.coerceAtLeast(1)
        dataStore.edit { prefs ->
            prefs[KEY_DEFAULT_PAO_DAYS] = sanitized
        }
    }
}
