package com.gastos.feature.settings

/** Efectos locales de una cuenta que deben apagarse al borrarla. */
interface AccountLocalStateCleaner {
    suspend fun clearWalletCapture(): Boolean
    suspend fun clearBillingState(): Boolean
}
