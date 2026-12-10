package com.gastos.repository

import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.domain.account.SubscriptionInfo
import com.gastos.domain.account.SubscriptionLinkState
import com.gastos.domain.account.SubscriptionPurchase
import kotlinx.coroutines.flow.StateFlow

/** Verificación/vínculo de compras y estado de la suscripción IA. */
interface AccountSubscriptionRepository {

    val sessionState: StateFlow<AccountSessionState>

    val linkState: StateFlow<SubscriptionLinkState>

    /** Limpia el aviso de vínculo ya leído; no toca la sesión ni la compra. */
    suspend fun clearLinkError()

    suspend fun verifyAiSubscription(purchase: SubscriptionPurchase): ApiResult<VerifiedSubscription>

    /** Reintento manual del vínculo con la compra que Play tiene en este dispositivo. */
    suspend fun retryLink(): ApiResult<VerifiedSubscription>

    /** `POST /v2/subscriptions/verify` con `product_type: "inapp"` para el Pro antiguo. */
    suspend fun linkLegacyPremium(purchaseToken: String): ApiResult<Unit>

    suspend fun refreshStatus(): ApiResult<SubscriptionStatus>

    /**
     * Recupera el slot de este móvil llamando a `/session` (LRU). Solo se invoca tras una
     * confirmación explícita: nunca reintenta `/status` con un token que el servidor ya rechazó.
     */
    suspend fun recoverDeviceSlot(): ApiResult<VerifiedSubscription>

    /** Desactiva la IA gestionada y deja el motivo visible sin borrar el resto de la cuenta. */
    suspend fun disableManaged(reason: String, needsRelink: Boolean)

    suspend fun signOutLocal()
}
