package com.gastos.feature.settings

/** Efectos locales de una cuenta que deben apagarse al borrarla. */
interface AccountLocalStateCleaner {
    fun clearWalletCapture(): Boolean
    fun clearBillingState(): Boolean
}
