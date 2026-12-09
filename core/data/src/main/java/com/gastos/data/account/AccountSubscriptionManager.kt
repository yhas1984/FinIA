package com.gastos.data.account

import android.content.Context
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.domain.account.SubscriptionLinkState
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Aviso accionable cuando el servidor rechaza una cuarta instalación. */
internal const val DEVICE_LIMIT_MESSAGE =
    "Esta suscripción ya está activa en 3 dispositivos. Reintenta la vinculación para " +
        "sustituir al más antiguo o espera 30 días a que caduque."

@Singleton
class AccountSubscriptionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val auth: AccountAuthRepository,
    private val api: FinAiApiClient,
    private val store: AccountSessionStore,
    private val purchases: AccountPurchaseProvider
) : AiSessionProvider, AccountSubscriptionRepository {

    private val refreshMutex = Mutex()
    private val _linkState = MutableStateFlow(SubscriptionLinkState())
    override val linkState: StateFlow<SubscriptionLinkState> = _linkState.asStateFlow()

    /**
     * Último fallo de renovación que la UI debe explicar (p. ej. límite de dispositivos).
     * Evita que `refreshStatus` lo degrade a un 401 genérico «Vuelve a vincular».
     */
    private var lastRefreshFailure: ApiResult.Failure? = null

    override val state: StateFlow<AccountSessionState> = store.state
    override val sessionState: StateFlow<AccountSessionState> = store.state

    override suspend fun sessionToken(forceRefresh: Boolean): String? {
        val current = store.state.value
        val expiry = current.sessionExpiresAtMillis
        val tokenValid = current.sessionToken != null &&
            (expiry == null || expiry > System.currentTimeMillis() + 30_000L)
        if (!forceRefresh && tokenValid) return current.sessionToken
        return refreshMutex.withLock {
            if (!forceRefresh) {
                val cached = store.state.value
                val cachedExpiry = cached.sessionExpiresAtMillis
                val stillValid = cached.sessionToken != null &&
                    (cachedExpiry == null || cachedExpiry > System.currentTimeMillis() + 30_000L)
                if (stillValid) return@withLock cached.sessionToken
            }
            refreshLocked()?.sessionToken
        }
    }

    override suspend fun recordQuota(quota: QuotaSnapshot?) {
        if (quota == null) return
        store.updateQuota(quota)
        if (quota.aviso80 && store.state.value.warning == null) {
            store.setWarning(
                "Has usado el 80 % de tu cuota mensual de IA. Te quedan " +
                    "${quota.escaneosRestantes ?: 0} escaneos y ${quota.consultasRestantes ?: 0} consultas."
            )
        } else if (!quota.aviso80 && store.state.value.warning != null) {
            store.setWarning(null)
        }
    }

    override suspend fun disableManaged(reason: String, needsRelink: Boolean) {
        store.setManagedEnabled(false)
        store.setNeedsRelink(needsRelink)
        store.setWarning(reason)
    }

    override suspend fun enableManaged() {
        store.setManagedEnabled(true)
        store.setNeedsRelink(false)
        store.setWarning(null)
    }

    override suspend fun verifyAiSubscription(
        purchase: SubscriptionPurchase
    ): ApiResult<VerifiedSubscription> {
        _linkState.value = SubscriptionLinkState(linking = true)
        val idToken = auth.currentIdToken(forceRefresh = false)
        if (idToken == null) {
            return failLink("Inicia sesión para vincular tu suscripción de IA.", "SIN_CUENTA")
        }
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
        return when (result) {
            is ApiResult.Success -> {
                val token = result.value.sessionToken
                if (token.isNullOrBlank()) {
                    return failLink(
                        "Google Play confirmó la compra, pero FinAI no pudo crear la sesión de IA. Reintenta vincular.",
                        "SIN_SESION"
                    )
                }
                store.saveVerifiedSubscription(
                    sessionToken = token,
                    expiresAt = result.value.expiresAt,
                    subscription = result.value.subscription,
                    quota = result.value.quota.copy(aviso80 = result.value.aviso80),
                    productId = purchase.productId,
                    basePlanId = result.value.subscription?.basePlanId ?: purchase.basePlanId
                )
                lastRefreshFailure = null
                _linkState.value = SubscriptionLinkState(linked = true)
                result
            }
            is ApiResult.Failure -> {
                if (result.code == "LIMITE_DISPOSITIVOS") {
                    failLink(DEVICE_LIMIT_MESSAGE, "LIMITE_DISPOSITIVOS")
                } else {
                    failLink(result.message, result.code ?: "ERROR")
                }
            }
        }
    }

    override suspend fun retryLink(): ApiResult<VerifiedSubscription> {
        val purchase = purchases.aiSubscriptionPurchase.value
            ?: return failLink("No encontramos una suscripción activa en Google Play.", "SIN_COMPRA")
        return verifyAiSubscription(purchase)
    }

    override suspend fun linkLegacyPremium(purchaseToken: String): ApiResult<Unit> {
        val idToken = auth.currentIdToken(forceRefresh = false)
            ?: return ApiResult.Failure(401, "SIN_CUENTA", "Vuelve a iniciar sesión para vincular Pro.")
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
        val token = sessionToken(forceRefresh = false) ?: return lastRefreshFailure
            ?: ApiResult.Failure(
                httpStatus = 401,
                code = "TOKEN_INVALIDO",
                message = "Tu sesión de IA ha caducado. Vuelve a vincular la suscripción."
            )
        return when (val result = api.subscriptionStatus(token, refresh = false)) {
            is ApiResult.Success -> {
                lastRefreshFailure = null
                applyStatus(result.value)
                result
            }
            is ApiResult.Failure -> {
                if (isDefinitiveInactivity(result)) {
                    // Reembolso, revocación o entitlement eliminado: no conservar la sesión
                    // ACTIVA hasta 7 días. Un 429, 5xx o fallo de red no entra aquí.
                    markSubscriptionInactive()
                } else if (result.code == "TOKEN_INVALIDO") {
                    val refreshed = refreshMutex.withLock { refreshLocked() }?.sessionToken
                    if (refreshed != null && refreshed != token) {
                        when (val retried = api.subscriptionStatus(refreshed, refresh = false)) {
                            is ApiResult.Success -> {
                                lastRefreshFailure = null
                                applyStatus(retried.value)
                            }
                            is ApiResult.Failure -> markSubscriptionInactive()
                        }
                    } else if (lastRefreshFailure?.code != "LIMITE_DISPOSITIVOS") {
                        markSubscriptionInactive()
                    }
                }
                lastRefreshFailure ?: result
            }
        }
    }

    private suspend fun applyStatus(value: SubscriptionStatus) {
        store.updateQuota(value.quota.copy(aviso80 = value.aviso80))
        if (value.estado in ACTIVE_STATES) {
            store.setSubscription(value.subscription ?: store.state.value.subscription)
            store.setNeedsRelink(false)
            store.setManagedEnabled(true)
            store.markStatusChecked(System.currentTimeMillis())
        } else {
            markSubscriptionInactive()
        }
    }

    private suspend fun markSubscriptionInactive() {
        // No conservar una suscripción antigua ACTIVA: Premium mostraría
        // «activa y vinculada» con un warning de que no lo está.
        lastRefreshFailure = null
        store.setSubscription(null)
        store.setNeedsRelink(true)
        store.setManagedEnabled(false)
        store.setWarning("Tu suscripción de IA no está activa. Sigues en modo manual o con tu clave.")
        // Una respuesta explícita de inactividad también es una verificación fresca.
        store.markStatusChecked(System.currentTimeMillis())
    }

    override suspend fun signOutLocal() {
        lastRefreshFailure = null
        store.clearAll()
        _linkState.value = SubscriptionLinkState()
    }

    private suspend fun failLink(message: String, code: String): ApiResult<VerifiedSubscription> {
        _linkState.value = SubscriptionLinkState(linked = false, error = message)
        return ApiResult.Failure(0, code, message)
    }

    private suspend fun refreshLocked(): VerifiedSubscription? {
        val idToken = auth.currentIdToken(forceRefresh = false) ?: return null
        // El token de compra se consulta a Play; nunca se persiste en el almacén de sesión.
        val purchase = purchases.aiSubscriptionPurchase.value
        if (purchase != null) {
            verifyPurchaseLocked(idToken, purchase)?.let { return it }
        }
        // Sin compra local (segundo móvil) o si Play falla, el servidor puede renovar la sesión
        // por titularidad de la cuenta. Así el JWT de 24 h no obliga a revincular ni revoca Pro.
        return renewSessionLocked(idToken)
    }

    private suspend fun verifyPurchaseLocked(
        idToken: String,
        purchase: SubscriptionPurchase
    ): VerifiedSubscription? = when (
        val result = api.verifySubscription(
            idToken,
            VerifySubscriptionRequest(
                packageName = context.packageName,
                productType = "subs",
                productId = store.state.value.subscription?.productId ?: purchase.productId,
                // Play/backend manda: el plan persistido de la verificación tiene prioridad.
                basePlanId = store.state.value.subscription?.basePlanId ?: purchase.basePlanId,
                purchaseToken = purchase.purchaseToken
            )
        )
    ) {
        is ApiResult.Success -> {
            val value = result.value
            val token = value.sessionToken
            if (token != null) {
                store.saveVerifiedSubscription(
                    sessionToken = token,
                    expiresAt = value.expiresAt,
                    subscription = value.subscription,
                    quota = value.quota.copy(aviso80 = value.aviso80),
                    productId = purchase.productId,
                    basePlanId = value.subscription?.basePlanId ?: purchase.basePlanId
                )
                lastRefreshFailure = null
                _linkState.value = SubscriptionLinkState(linked = true)
                value
            } else {
                null
            }
        }
        is ApiResult.Failure -> null
    }

    private suspend fun renewSessionLocked(idToken: String? = null): VerifiedSubscription? {
        val token = idToken ?: auth.currentIdToken(forceRefresh = false) ?: return null
        return when (val result = api.renewSession(token)) {
            is ApiResult.Success -> {
                val value = result.value
                val sessionToken = value.sessionToken
                if (sessionToken != null) {
                    store.saveVerifiedSubscription(
                        sessionToken = sessionToken,
                        expiresAt = value.expiresAt,
                        subscription = value.subscription,
                        quota = value.quota.copy(aviso80 = value.aviso80),
                        productId = value.subscription?.productId
                            ?: store.state.value.subscription?.productId.orEmpty(),
                        basePlanId = value.subscription?.basePlanId
                            ?: store.state.value.subscription?.basePlanId
                    )
                    lastRefreshFailure = null
                    _linkState.value = SubscriptionLinkState(linked = true)
                    value
                } else {
                    null
                }
            }
            is ApiResult.Failure -> {
                if (isDefinitiveInactivity(result)) {
                    // El servidor confirma que la cuenta ya no tiene suscripción: limpiar el
                    // store evita conceder Pro durante 7 días con una sesión heredada.
                    markSubscriptionInactive()
                } else if (result.code == "LIMITE_DISPOSITIVOS") {
                    markDeviceLimit()
                    lastRefreshFailure = result.copy(message = DEVICE_LIMIT_MESSAGE)
                } else {
                    lastRefreshFailure = null
                }
                null
            }
        }
    }

    /**
     * El servidor nuevo sustituye al dispositivo más antiguo, así que este aviso solo
     * aparece contra un Worker antiguo o un rechazo explícito. La clave es no degradarlo
     * a «Vuelve a vincular»: el usuario debe saber que el problema es el límite de móviles.
     */
    private suspend fun markDeviceLimit() {
        store.setNeedsRelink(true)
        store.setManagedEnabled(false)
        store.setWarning(DEVICE_LIMIT_MESSAGE)
        store.markStatusChecked(System.currentTimeMillis())
        _linkState.value = SubscriptionLinkState(linked = false, error = DEVICE_LIMIT_MESSAGE)
    }

    private fun isDefinitiveInactivity(result: ApiResult.Failure): Boolean =
        result.httpStatus == 403 && result.code == "SIN_SUSCRIPCION"

    private companion object {
        const val PREMIUM_PRODUCT_ID = "finai_premium"
        val ACTIVE_STATES = setOf("ACTIVA", "EN_GRACIA", "CANCELADA_CON_ACCESO")
    }
}
