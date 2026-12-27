package com.gastos.data.account

import com.gastos.domain.account.AiSessionAccess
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

    override suspend fun clearLinkError() {
        if (_linkState.value.error != null) {
            _linkState.value = _linkState.value.copy(error = null)
        }
    }

    override val state: StateFlow<AccountSessionState> = store.state
    override val sessionState: StateFlow<AccountSessionState> = store.state

    // A Play period can end before the session token expires. Re-check under the mutex
    // so concurrent callers share the verification of a renewal with the same purchase token.
    private fun cachedSessionToken(): String? {
        val session: AccountSessionState = store.state.value
        val nowMs: Long = System.currentTimeMillis()
        if (AiSessionAccess.playPeriodEnded(session.subscription?.finPeriodoPlay, nowMs)) return null
        val expiry: Long? = session.sessionExpiresAtMillis
        return session.sessionToken?.takeIf { expiry == null || expiry > nowMs + TOKEN_MARGIN_MS }
    }

    override suspend fun sessionToken(forceRefresh: Boolean): String? {
        if (!forceRefresh) cachedSessionToken()?.let { return it }
        return refreshMutex.withLock {
            if (!forceRefresh) cachedSessionToken()?.let { return@withLock it }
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
        // Defensa extra: el móvil expulsado no se reañade desde un vínculo normal. La única
        // vía es recoverDeviceSlot(), que llama a /session tras la confirmación del diálogo.
        if (store.state.value.deviceUnlinked) {
            return ApiResult.Failure(
                httpStatus = 403,
                code = "DISPOSITIVO_NO_VINCULADO",
                message = DEVICE_UNLINKED_MESSAGE
            )
        }
        _linkState.value = SubscriptionLinkState(linking = true)
        val idToken = auth.currentIdToken(forceRefresh = false)
        if (idToken == null) {
            return failLink(
                "Inicia sesión para vincular tu suscripción de IA.",
                "SIN_CUENTA",
                0
            )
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
                        "SIN_SESION",
                        0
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
                _linkState.value = SubscriptionLinkState(linked = true)
                result
            }
            is ApiResult.Failure -> failLink(
                result.message,
                result.code ?: "ERROR",
                result.httpStatus
            )
        }
    }

    override suspend fun retryLink(): ApiResult<VerifiedSubscription> {
        val purchase = purchases.aiSubscriptionPurchase.value
            ?: return failLink(
                "No encontramos una suscripción activa en Google Play.",
                "SIN_COMPRA",
                0
            )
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
        val token = sessionToken(forceRefresh = false) ?: run {
            // Si el guard de dispositivo dejó la sesión en null, no es un token caducado: la
            // tarjeta ya explica el caso y ofrece «Recuperar este móvil».
            val unlinked = store.state.value.deviceUnlinked
            return ApiResult.Failure(
                httpStatus = if (unlinked) 403 else 401,
                code = if (unlinked) "DISPOSITIVO_NO_VINCULADO" else "TOKEN_INVALIDO",
                message = if (unlinked) DEVICE_UNLINKED_MESSAGE
                else "Tu sesión de IA ha caducado. Vuelve a vincular la suscripción."
            )
        }
        return when (val result = api.subscriptionStatus(token, refresh = false)) {
            is ApiResult.Success -> {
                applyStatus(result.value)
                result
            }
            is ApiResult.Failure -> {
                when {
                    isDeviceUnlinked(result) -> markDeviceUnlinked()
                    isDefinitiveInactivity(result) -> {
                        // Reembolso, revocación o entitlement eliminado: no conservar la sesión
                        // ACTIVA hasta 7 días. Un 429, 5xx o fallo de red no entra aquí.
                        markSubscriptionInactive()
                    }
                    result.code == "TOKEN_INVALIDO" -> {
                        val refreshed = refreshMutex.withLock { refreshLocked() }?.sessionToken
                        if (refreshed != null && refreshed != token) {
                            val retried = api.subscriptionStatus(refreshed, refresh = false)
                            when (retried) {
                                is ApiResult.Success -> applyStatus(retried.value)
                                is ApiResult.Failure -> handleDefinitiveFailure(retried)
                            }
                            return retried
                        }
                        // Only a definitive rejection during refresh invalidates the purchase.
                        // A network failure cannot establish that the subscription has ended.
                    }
                }
                result
            }
        }
    }

    private suspend fun applyStatus(value: SubscriptionStatus) {
        store.updateQuota(value.quota.copy(aviso80 = value.aviso80))
        if (value.estado in ACTIVE_STATES) {
            store.setSubscription(value.subscription ?: store.state.value.subscription)
            store.setNeedsRelink(false)
            store.setDeviceUnlinked(false)
            store.setManagedEnabled(true)
            store.setWarning(null)
            store.markStatusChecked(System.currentTimeMillis())
        } else {
            markSubscriptionInactive()
        }
    }

    private suspend fun markSubscriptionInactive() {
        // No conservar una suscripción antigua ACTIVA: Premium mostraría
        // «activa y vinculada» con un warning de que no lo está.
        store.setSubscription(null)
        store.setNeedsRelink(true)
        store.setDeviceUnlinked(false)
        store.setManagedEnabled(false)
        store.setWarning("Tu suscripción de IA no está activa. Sigues en modo manual o con tu clave.")
        // Una respuesta explícita de inactividad también es una verificación fresca.
        store.markStatusChecked(System.currentTimeMillis())
    }

    /**
     * El servidor confirma que este móvil perdió su slot, pero la suscripción sigue viva en la
     * cuenta. No se borra: el usuario puede recuperarla con una llamada explícita a `/session`.
     */
    override suspend fun markDeviceUnlinked() {
        store.setNeedsRelink(true)
        store.setDeviceUnlinked(true)
        store.setManagedEnabled(false)
        store.setWarning(DEVICE_UNLINKED_MESSAGE)
        store.markStatusChecked(System.currentTimeMillis())
    }

    private suspend fun handleDefinitiveFailure(result: ApiResult.Failure) {
        when {
            isDeviceUnlinked(result) -> markDeviceUnlinked()
            isDefinitiveInactivity(result) -> markSubscriptionInactive()
        }
    }

    override suspend fun signOutLocal() {
        store.clearAll()
        _linkState.value = SubscriptionLinkState()
    }

    private suspend fun failLink(
        message: String,
        code: String,
        httpStatus: Int
    ): ApiResult<VerifiedSubscription> {
        if (httpStatus == 403 && code == "DISPOSITIVO_NO_VINCULADO") {
            // El servidor ya dijo qué pasa: no se pinta un «Reintentar» ciego. La tarjeta
            // ofrece la recuperación explícita por /session.
            markDeviceUnlinked()
            _linkState.value = SubscriptionLinkState(linked = false, error = null)
            return ApiResult.Failure(httpStatus, code, message)
        }
        // Solo un fallo definitivo (401 o 403 de inactividad real) se persiste. Un timeout,
        // un 5xx o un 429 dejan solo el error transitorio en memoria para reintentar.
        val definitive = httpStatus == 401 ||
            (httpStatus == 403 && code == "SIN_SUSCRIPCION")
        if (definitive) {
            store.setNeedsRelink(true)
            store.setWarning(message)
        }
        _linkState.value = SubscriptionLinkState(linked = false, error = message)
        return ApiResult.Failure(httpStatus, code, message)
    }

    private suspend fun refreshLocked(): VerifiedSubscription? {
        // Un móvil expulsado solo recupera el slot con la confirmación explícita de la tarjeta
        // (/session desde recoverDeviceSlot). Ni /verify ni /session en segundo plano deben
        // reañadirlo por su cuenta.
        if (store.state.value.deviceUnlinked) return null
        val idToken = auth.currentIdToken(forceRefresh = false) ?: return null
        // Un token caducado no prueba que el móvil siga en los slots. Preguntarlo antes evita
        // que /verify o /session lo reañadan en silencio y expulsen a otro móvil.
        if (!deviceSlotStillLinked(idToken)) return null
        // El token de compra se consulta a Play; nunca se persiste en el almacén de sesión.
        val purchase = purchases.aiSubscriptionPurchase.value
        if (purchase != null) {
            verifyPurchaseLocked(idToken, purchase)?.let { return it }
            // El dispositivo expulsado no se auto-recupera en silencio: la app debe confirmar
            // la sustitución con /session desde la tarjeta.
            if (store.state.value.deviceUnlinked) return null
        }
        // Sin compra local (segundo móvil) o si Play falla, el servidor puede renovar la sesión
        // por titularidad de la cuenta. Así el JWT de 24 h no obliga a revincular ni revoca Pro.
        return renewSessionLocked(idToken)
    }

    /**
     * Comprueba el slot sin mutar nada antes de renovar. Solo un 403 de dispositivo marca el
     * flujo de recuperación; un fallo de red, un 5xx o `SIN_SUSCRIPCION` no bloquean la
     * renovación normal (el servidor volverá a decidir con las mismas reglas).
     */
    private suspend fun deviceSlotStillLinked(idToken: String): Boolean {
        // Sin sesión previa no hay nada que comprobar: es un vínculo nuevo o una recuperación
        // explícita, que pasan por sus propias reglas.
        if (store.state.value.sessionToken == null) return true
        return when (val result = api.checkDeviceSlot(idToken)) {
            is ApiResult.Success -> true
            is ApiResult.Failure -> {
                if (isDeviceUnlinked(result)) {
                    markDeviceUnlinked()
                    false
                } else {
                    true
                }
            }
        }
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
                _linkState.value = SubscriptionLinkState(linked = true)
                value
            } else {
                null
            }
        }
        is ApiResult.Failure -> {
            handleDefinitiveFailure(result)
            null
        }
    }

    /**
     * Recupera el slot perdido con una llamada explícita a `/session`. Se usa solo tras la
     * confirmación del usuario; reintentar `/status` con el mismo token nunca lo recuperaría.
     */
    override suspend fun recoverDeviceSlot(): ApiResult<VerifiedSubscription> {
        val idToken = auth.currentIdToken(forceRefresh = true)
            ?: return ApiResult.Failure(
                httpStatus = 401,
                code = "SIN_CUENTA",
                message = "Inicia sesión para recuperar la IA en este móvil."
            )
        // recover=true es la confirmación explícita del diálogo: solo aquí puede sustituir a otro.
        return when (val result = api.renewSession(idToken, recover = true)) {
            is ApiResult.Success -> {
                val value = result.value
                val sessionToken = value.sessionToken
                if (sessionToken == null) {
                    ApiResult.Failure(
                        httpStatus = 0,
                        code = "SIN_SESION",
                        message = "El servidor no devolvió una sesión. Reintenta en unos minutos."
                    )
                } else {
                    saveRenewed(value, sessionToken)
                    _linkState.value = SubscriptionLinkState(linked = true)
                    result
                }
            }
            is ApiResult.Failure -> {
                handleDefinitiveFailure(result)
                result
            }
        }
    }

    private suspend fun renewSessionLocked(idToken: String? = null): VerifiedSubscription? {
        val token = idToken ?: auth.currentIdToken(forceRefresh = false) ?: return null
        return when (val result = api.renewSession(token)) {
            is ApiResult.Success -> {
                val value = result.value
                val sessionToken = value.sessionToken
                if (sessionToken != null) {
                    saveRenewed(value, sessionToken)
                    _linkState.value = SubscriptionLinkState(linked = true)
                    value
                } else {
                    null
                }
            }
            is ApiResult.Failure -> {
                handleDefinitiveFailure(result)
                null
            }
        }
    }

    private suspend fun saveRenewed(value: VerifiedSubscription, sessionToken: String) {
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
    }

    private fun isDefinitiveInactivity(result: ApiResult.Failure): Boolean =
        result.httpStatus == 403 && result.code == "SIN_SUSCRIPCION"

    private fun isDeviceUnlinked(result: ApiResult.Failure): Boolean =
        result.httpStatus == 403 && result.code == "DISPOSITIVO_NO_VINCULADO"

    private companion object {
        const val TOKEN_MARGIN_MS: Long = 30_000L
        const val PREMIUM_PRODUCT_ID = "finai_premium"
        const val DEVICE_UNLINKED_MESSAGE =
            "Este móvil ya no está entre los 3 vinculados a tu IA. Recupéralo para volver a usarla."
        val ACTIVE_STATES = setOf("ACTIVA", "EN_GRACIA", "CANCELADA_CON_ACCESO")
    }
}
