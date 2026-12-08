package com.gastos.data.account

import com.gastos.local.database.AppDatabase
import com.gastos.repository.LocalDataCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Borra todas las tablas de Room; nunca toca archivos del usuario fuera de la base de datos. */
@Singleton
class AndroidLocalDataCleaner @Inject constructor(
    private val database: AppDatabase
) : LocalDataCleaner {
    override suspend fun clearLocalData() {
        withContext(Dispatchers.IO) { database.clearAllTables() }
    }
}
