package com.gastos.di

import com.gastos.repository.LocalDataCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Borrado local completo tras eliminar la cuenta: Room (incluida la cola de sincronización
 * remota), clave BYOK, instrucciones, consentimiento de IA, ajustes de perfil/fiscalidad,
 * copias previas a migraciones (`noBackupFilesDir/db_migration_backups`), snapshots de Sheets,
 * imágenes de facturas, borradores de documentos y diario de subida a la nube.
 * Nunca toca Drive/Sheets ni archivos externos al sandbox de la app.
 *
 * Las operaciones son costuras inyectables: si una falla se intentan las demás y se
 * propaga el primer error para que la UI avise de limpieza parcial.
 */
class AppLocalDataCleaner(
    private val clearDatabases: suspend () -> Unit,
    private val clearSettings: suspend () -> Unit,
    private val clearMigrationBackups: () -> Unit,
    private val clearUserFiles: () -> Unit
) : LocalDataCleaner {

    override suspend fun clearLocalData() {
        withContext(Dispatchers.IO) {
            var failure: Throwable? = null
            runCatching { clearDatabases() }.onFailure { failure = failure ?: it }
            runCatching { clearSettings() }.onFailure { failure = failure ?: it }
            runCatching { clearMigrationBackups() }.onFailure { failure = failure ?: it }
            runCatching { clearUserFiles() }.onFailure { failure = failure ?: it }
            failure?.let { throw it }
        }
    }
}
