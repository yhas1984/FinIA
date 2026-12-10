package com.gastos.repository

import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.domain.account.SubscriptionInfo
import kotlinx.coroutines.flow.StateFlow

/** Persistencia local de la sesión IA (token, plan, cuota y aviso del 80 %). */
interface AccountSessionStore {

    val state: StateFlow<AccountSessionState>

    suspend fun saveVerifiedSubscription(
        sessionToken: String,
        expiresAt: String?,
        subscription: SubscriptionInfo?,
        quota: QuotaSnapshot,
        productId: String,
        basePlanId: String?
    )

    suspend fun updateQuota(quota: QuotaSnapshot?)

    suspend fun setSubscription(subscription: SubscriptionInfo?)

    /** Fija la frescura del estado de suscripción confirmado por `/v2`. */
    suspend fun markStatusChecked(atMs: Long)

    suspend fun setManagedEnabled(enabled: Boolean)

    suspend fun setNeedsRelink(enabled: Boolean)

    /** Marca que este móvil ya no está entre los 3 slots, sin borrar la suscripción. */
    suspend fun setDeviceUnlinked(unlinked: Boolean)

    suspend fun setWarning(message: String?)

    suspend fun clearSession()

    suspend fun clearAll()
}
