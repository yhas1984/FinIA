package com.gastos.repository

import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.domain.account.SubscriptionInfo
import com.gastos.domain.account.SubscriptionPurchase
import kotlinx.coroutines.flow.StateFlow

/** Verificación/vínculo de compras y estado de la suscripción IA. */
interface AccountSubscriptionRepository {

    val sessionState: StateFlow<AccountSessionState>

    suspend fun verifyAiSubscription(purchase: SubscriptionPurchase): ApiResult<VerifiedSubscription>

    /** `POST /v2/subscriptions/verify` con `product_type: "inapp"` para el Pro antiguo. */
    suspend fun linkLegacyPremium(purchaseToken: String): ApiResult<Unit>

    suspend fun refreshStatus(): ApiResult<SubscriptionStatus>

    suspend fun signOutLocal()
}
