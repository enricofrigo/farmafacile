package eu.frigo.farmafacile.domain.repository

import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    fun getExpiryReminderDays(): Flow<Int>
    suspend fun setExpiryReminderDays(days: Int)
    fun hasInitializedDefaultList(): Flow<Boolean>
    suspend fun setDefaultListInitialized(initialized: Boolean)
}
