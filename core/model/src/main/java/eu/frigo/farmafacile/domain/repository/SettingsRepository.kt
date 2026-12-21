package eu.frigo.farmafacile.domain.repository

import eu.frigo.farmafacile.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

interface SettingsRepository {
    fun getExpiryReminderDays(): Flow<Int>
    suspend fun setExpiryReminderDays(days: Int)
    fun hasInitializedDefaultList(): Flow<Boolean>
    suspend fun setDefaultListInitialized(initialized: Boolean)
    fun isCatalogAutoSyncEnabled(): Flow<Boolean>
    suspend fun setCatalogAutoSyncEnabled(enabled: Boolean)
    fun isCatalogBannerDismissed(): Flow<Boolean>
    suspend fun setCatalogBannerDismissed(dismissed: Boolean)
    fun getDefaultListId(): Flow<String?> = flowOf(null)
    suspend fun setDefaultListId(listId: String?) = Unit
    fun getThemeMode(): Flow<ThemeMode> = flowOf(ThemeMode.SYSTEM)
    suspend fun setThemeMode(mode: ThemeMode) = Unit
    fun isDynamicColorEnabled(): Flow<Boolean> = flowOf(true)
    suspend fun setDynamicColorEnabled(enabled: Boolean) = Unit
}
