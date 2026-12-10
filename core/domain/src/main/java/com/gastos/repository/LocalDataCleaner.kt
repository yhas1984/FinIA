package com.gastos.repository

/** Borra los datos locales de Room solo tras un borrado de cuenta confirmado. */
interface LocalDataCleaner {
    suspend fun clearLocalData()
}
