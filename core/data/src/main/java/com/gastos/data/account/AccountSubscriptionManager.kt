package com.gastos.data.account

import android.content.Context
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.domain.account.SubscriptionPurchase
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountPurchaseProvider
import com.gastos.repository.AccountSessionStore
import com.gastos.repository.AccountSubscriptionRepository
import com.gastos.repository.AiSessionProvider
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.SubscriptionStatus
import com.gastos.repository.VerifiedSubscription
import com.gastos.repository.VerifySubscriptionRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AccountSubscriptionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val auth: AccountAuthRepository,
    private val api: FinAiApiClient,
    private val store: AccountSessionStore,
    private val purchases: AccountPurchaseProvider
) : AiSessionProvider, AccountSubscriptionRepository {

    private val refreshMutex = Mutex()

    override val state: StateFlow<AccountSessionState> = store.state
    override val sessionState: StateFlow<AccountSessionState> = store.state

    override suspend fun sessionToken(forceRefresh: Boolean): String? {
        val current = store.state.value
        if (!forceRefresh && current.sessionToken != null) return current.sessionToken
        return refreshMutex.withLock {
            if (!forceRefresh) {
                val cached = store.state.value.sessionToken
                if (cached != null) return@withLock cached
            }
            refreshLocked()?.sessionToken
        }
    }

    override suspend fun recordQuota(quota: QuotaSnapshot?) {
        store.updateQuota(quota)
        if (quota?.aviso80 == true && store.state.value.warning == null) {
            store.setWarning(
                "Has usado el 80 % de tu cuota mensual de IA. Te quedan " +
                    "${quota.escaneosRestantes ?: 0} escaneos y ${quota.consultasRestantes ?: 0} consultas."
            )
        }
    }

    override suspend fun disableManaged(reason: String) {
        store.setManagedEnabled(false)
        store.setWarning(reason)
    }

    override suspend fun enableManaged() {
        store.setManagedEnabled(true)
        store.setWarning(null)
    }

    override suspend fun verifyAiSubscription(
        purchase: SubscriptionPurchase
    ): ApiResult<VerifiedSubscription> {
        val idToken = auth.currentIdToken(forceRefresh = false)
            ?: return ApiResult.Failure(401, "TOKEN_INVALIDO", "Vuelve a iniciar sesión para vincular la suscripción.")
        val result = api.verifySubscription(
            idToken,
            VerifySubscriptionRequest(
                packageName = context.packageName,
                productType = "subs",
                productId = purchase.productId,
                basePlanId = purchase.basePlanId,
                purchaseToken = purchase.purchaseToken
            )
        )
        if (result is ApiResult.Success) {
            result.value.sessionToken?.let { token ->
                store.saveVerifiedSubscription(
                    sessionToken = token,
                    expiresAt = result.value.expiresAt,
                    subscription = result.value.subscription,
                    quota = result.value.quota.copy(aviso80 = result.value.aviso80),
                    purchaseToken = purchase.purchaseToken,
                    productId = purchase.productId,
                    basePlanId = purchase.basePlanId
                )
            }
        }
        return result
    }

    override suspend fun linkLegacyPremium(purchaseToken: String): ApiResult<Unit> {
        val idToken = auth.currentIdToken(forceRefresh = false)
            ?: return ApiResult.Failure(401, "TOKEN_INVALIDO", "Vuelve a iniciar sesión para vincular Pro.")
        return when (
            val result = api.verifySubscription(
                idToken,
                VerifySubscriptionRequest(
                    packageName = context.packageName,
                    productType = "inapp",
                    productId = PREMIUM_PRODUCT_ID,
                    purchaseToken = purchaseToken
                )
            )
        ) {
            is ApiResult.Success -> ApiResult.Success(Unit)
            is ApiResult.Failure -> result
        }
    }

    override suspend fun refreshStatus(): ApiResult<SubscriptionStatus> {
        val token = sessionToken(forceRefresh = false) ?: return ApiResult.Failure(
            httpStatus = 401,
            code = "TOKEN_INVALIDO",
            message = "Tu sesión de IA ha caducado. Vuelve a verificar la suscripción."
        )
        return when (val result = api.subscriptionStatus(token, refresh = false)) {
            is ApiResult.Success -> {
                val value = result.value
                store.setSubscription(value.subscription)
                store.updateQuota(value.quota.copy(aviso80 = value.aviso80))
                if (value.estado in ACTIVE_STATES) {
                    store.setManagedEnabled(true)
                } else {
                    store.setManagedEnabled(false)
                    store.setWarning("Tu suscripción de IA no está activa. Sigues en modo manual o con tu clave.")
                }
                result
            }
            is ApiResult.Failure -> {
                if (result.code == "TOKEN_INVALIDO") {
                    val refreshed = refreshMutex.withLock { refreshLocked() }
                        ?.sessionToken
                    if (refreshed != null && refreshed != token) {
                        val retried = api.subscriptionStatus(refreshed, refresh = false)
                        if (retried is ApiResult.Success) {
                            store.setSubscription(retried.value.subscription)
                            store.updateQuota(retried.value.quota.copy(aviso80 = retried.value.aviso80))
                        }
                    }
                }
                result
            }
        }
    }

    override suspend fun signOutLocal() {
        store.clearSession()
    }

    private suspend fun refreshLocked(): VerifiedSubscription? {
        val idToken = auth.currentIdToken(forceRefresh = false) ?: return null
        val purchase = store.state.value.let { state ->
            val token = state.purchaseToken
            if (token == null) purchases.aiSubscriptionPurchase.value
            else SubscriptionPurchase(
                purchaseToken = token,
                productId = state.productId ?: AI_SUBSCRIPTION_PRODUCT_ID,
                basePlanId = state.basePlanId
            )
        } ?: return null
        return when (
            val result = api.verifySubscription(
                idToken,
                VerifySubscriptionRequest(
                    packageName = context.packageName,
                    productType = "subs",
                    productId = purchase.productId,
                    basePlanId = purchase.basePlanId,
                    purchaseToken = purchase.purchaseToken
                )
            )
        ) {
            is ApiResult.Success -> {
                val value = result.value
                val sessionToken = value.sessionToken
                if (sessionToken != null) {
                    store.saveVerifiedSubscription(
                        sessionToken = sessionToken,
                        expiresAt = value.expiresAt,
                        subscription = value.subscription,
                        quota = value.quota.copy(aviso80 = value.aviso80),
                        purchaseToken = purchase.purchaseToken,
                        productId = purchase.productId,
                        basePlanId = purchase.basePlanId
                    )
                }
                value
            }
            is ApiResult.Failure -> null
        }
    }

    private companion object {
        const val PREMIUM_PRODUCT_ID = "finai_premium"
        const val AI_SUBSCRIPTION_PRODUCT_ID = "finai_ai_150"
        val ACTIVE_STATES = setOf("ACTIVA", "EN_GRACIA", "CANCELADA_CON_ACCESO")
    }
}
