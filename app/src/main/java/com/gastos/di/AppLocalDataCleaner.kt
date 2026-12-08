package com.gastos.di

import com.gastos.feature.settings.SettingsRepository
import com.gastos.local.database.AppDatabase
import com.gastos.repository.LocalDataCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Borrado local completo tras eliminar la cuenta: Room + clave BYOK, instrucciones,
 * consentimiento de IA y ajustes de perfil/fiscalidad. Nunca toca Drive/Sheets ni
 * archivos externos al sandbox de la app.
 */
@Singleton
class AppLocalDataCleaner @Inject constructor(
    private val database: AppDatabase,
    private val settingsRepository: SettingsRepository
) : LocalDataCleaner {
    override suspend fun clearLocalData() {
        withContext(Dispatchers.IO) {
            var failure: Throwable? = null
            runCatching { database.clearAllTables() }.onFailure { failure = failure ?: it }
            runCatching { settingsRepository.clearSensitiveUserData() }.onFailure { failure = failure ?: it }
            failure?.let { throw it }
        }
    }
}
