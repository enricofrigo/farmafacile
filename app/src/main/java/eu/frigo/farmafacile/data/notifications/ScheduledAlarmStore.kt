package eu.frigo.farmafacile.data.notifications

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.catch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private const val ALARM_REGISTRY_PREFS_NAME = "farmafacile_alarm_registry"

private val Context.alarmRegistryDataStore: DataStore<Preferences> by preferencesDataStore(
    name = ALARM_REGISTRY_PREFS_NAME
)

/**
 * Abstraction for persisting the set of currently scheduled alarm URIs so obsolete alarms
 * can always be cancelled cleanly, even after a medicine or list is deleted or edited.
 */
interface ScheduledAlarmStore {
    suspend fun getScheduledUris(): Set<String>
    suspend fun saveScheduledUris(uris: Set<String>)
}

@Singleton
class DataStoreScheduledAlarmStore @Inject constructor(
    @ApplicationContext private val context: Context
) : ScheduledAlarmStore {

    companion object {
        private val KEY_SCHEDULED_URIS = stringSetPreferencesKey("scheduled_alarm_uris")
    }

    override suspend fun getScheduledUris(): Set<String> {
        val prefs = context.alarmRegistryDataStore.data
            .catch { exception ->
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .first()
        return prefs[KEY_SCHEDULED_URIS] ?: emptySet()
    }

    override suspend fun saveScheduledUris(uris: Set<String>) {
        context.alarmRegistryDataStore.edit { prefs ->
            prefs[KEY_SCHEDULED_URIS] = uris
        }
    }
}
