package com.gastos.feature.settings

import com.gastos.domain.account.AiSessionAccess
import com.gastos.domain.account.AccountAuthState
import com.gastos.domain.account.AccountProfileType
import com.gastos.domain.account.AccountSessionState
import com.gastos.extension.runBestEffort
import com.gastos.feature.ai.AIService
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountPurchaseProvider
import com.gastos.repository.AccountSubscriptionRepository
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.VerifiedSubscription
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

private const val RESUME_STATUS_REFRESH_DEBOUNCE_MS = 15L * 60L * 1000L
private const val STATUS_FRESHNESS_MS = 24L * 60L * 60L * 1000L

/** A Play renewal takes precedence over the normal daily status check. */
internal fun shouldRefreshStatusOnResume(session: AccountSessionState, nowMs: Long): Boolean {
    if (session.sessionToken == null || session.deviceUnlinked) return false
    if (AiSessionAccess.playPeriodEnded(session.subscription?.finPeriodoPlay, nowMs)) return true
    val checkedAt = session.lastStatusAtMs
    if (checkedAt == null || checkedAt <= 0L || checkedAt > nowMs) return true
    return nowMs - checkedAt > STATUS_FRESHNESS_MS
}

/**
 * Efectos de cuenta que no deben depender de que el usuario abra una pantalla:
 * sincroniza `PUT /v2/account/profile` al entrar/cambiar de perfil y verifica en `/v2`
 * las compras que Play entrega (Pro antiguo y suscripción IA).
 */
@Singleton
class AccountCoordinator @Inject constructor(
    private val auth: AccountAuthRepository,
    private val settingsRepository: SettingsRepository,
    private val subscriptionRepository: AccountSubscriptionRepository,
    private val purchases: AccountPurchaseProvider,
    private val api: FinAiApiClient,
    private val aiService: AIService,
    private val billingManager: BillingManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false

    /** Serializa el vínculo con `/v2` y la limpieza de una sesión huérfana al arrancar. */
    private val subscriptionLinkMutex = Mutex()

    /** Evita repetir la consulta de estado en reanudaciones seguidas de la misma sesión. */
    private var lastResumeStatusCheckAtMs: Long = 0L
    private var lastCheckedPeriodEnd: String? = null

    fun ensureStarted() {
        if (started) return
        started = true
        scope.launch {
            auth.state.collectLatest { state ->
                when (state) {
                    is AccountAuthState.SignedIn -> {
                        syncProfile()
                        // Un suscriptor cancelado en Play no debe conservar Pro indefinidamente:
                        // se reverifica el estado del servidor en cada arranque con sesión.
                        refreshSubscriptionStatus()
                        verifyPendingPurchases()
                    }
                    AccountAuthState.SignedOut -> {
                        subscriptionRepository.signOutLocal()
                        aiService.setManagedAiEnabled(false)
                    }
                    AccountAuthState.Unavailable -> Unit
                }
            }
        }
        scope.launch {
            settingsRepository.settings
                .map { it.userProfileMode }
                .distinctUntilChanged()
                .collectLatest {
                    if (auth.currentUser() != null) syncProfile()
                }
        }
        scope.launch {
            purchases.aiSubscriptionPurchase
                .filterNotNull()
                .distinctUntilChangedBy { it.purchaseToken }
                .collectLatest { purchase ->
                    linkWithBackoff(purchase)
                }
        }
        scope.launch {
            // No solo la transición true→false: una sesión persistida que arranca sin
            // compra activa en Play también debe limpiarse.
            cleanupOrphanManagedSession()
            var wasActive = billingManager.isAiSubscriptionActive.value
            billingManager.isAiSubscriptionActive.collect { active ->
                if (wasActive && !active) {
                    // Play revocó/expiró la compra: no conservar una sesión gestionada huérfana.
                    subscriptionRepository.signOutLocal()
                    aiService.setManagedAiEnabled(false)
                }
                wasActive = active
            }
        }
        scope.launch {
            purchases.premiumPurchaseToken
                .filterNotNull()
                .distinctUntilChanged()
                .collectLatest { token ->
                    subscriptionRepository.linkLegacyPremium(token)
                }
        }
        scope.launch {
            subscriptionRepository.sessionState
                .map { it.managedAiEnabled }
                .distinctUntilChanged()
                .collectLatest { aiService.setManagedAiEnabled(it) }
        }
    }

    private suspend fun syncProfile() {
        val idToken = auth.currentIdToken(forceRefresh = false) ?: return
        val settings = settingsRepository.settings.first()
        val localMode = settings.userProfileMode
        if (localMode == null) {
            // Primer login: leer el perfil remoto antes de inventar Autónomo y sobrescribirlo.
            when (val remote = api.getProfile(idToken)) {
                is ApiResult.Success -> when (remote.value.profileType?.lowercase()) {
                    "particular" -> settingsRepository.updateUserProfileMode(
                        com.gastos.domain.model.UserProfileMode.PARTICULAR
                    )
                    "autonomo" -> settingsRepository.updateUserProfileMode(
                        com.gastos.domain.model.UserProfileMode.AUTONOMO
                    )
                }
                is ApiResult.Failure -> Unit
            }
            return
        }
        val type = AccountProfileType.fromSettingsMode(localMode.name) ?: return
        api.updateProfile(idToken, type)
    }

    private suspend fun verifyPendingPurchases() {
        purchases.aiSubscriptionPurchase.value?.let { purchase -> linkWithBackoff(purchase) }
        purchases.premiumPurchaseToken.value?.let { token ->
            subscriptionRepository.linkLegacyPremium(token)
        }
    }

    /** Refresh each new expired period once, even within the usual resume debounce. */
    @Synchronized
    fun onAppResumed() {
        val now: Long = System.currentTimeMillis()
        val session: AccountSessionState = subscriptionRepository.sessionState.value
        if (!shouldRefreshStatusOnResume(session, now)) return
        val endedPeriod: String? = session.subscription?.finPeriodoPlay
            ?.takeIf { AiSessionAccess.playPeriodEnded(it, now) }
        val debounce: Long = if (endedPeriod != null) RENEWAL_RETRY_MS else RESUME_STATUS_REFRESH_DEBOUNCE_MS
        if (endedPeriod == lastCheckedPeriodEnd && now - lastResumeStatusCheckAtMs in 0L until debounce) return
        lastResumeStatusCheckAtMs = now
        lastCheckedPeriodEnd = endedPeriod
        scope.launch { refreshSubscriptionStatus() }
    }

    /**
     * Reverifica `/v2` al arrancar si hay sesión. Si el estado es inactivo o el token ya no
     * vale, `AccountSubscriptionManager` limpia la suscripción, marca `needsRelink` y revoca Pro.
     */
    internal suspend fun refreshSubscriptionStatus() {
        if (subscriptionRepository.sessionState.value.sessionToken == null) return
        runBestEffort("Refresh subscription") { subscriptionRepository.refreshStatus() }
    }

    /**
     * Si queda un `session_token` persistido pero Play ya no conserva la suscripción,
     * no se mantiene una sesión gestionada huérfana hasta que llegue un 403.
     *
     * Espera la consulta real a Play y la serializa con [linkWithBackoff]: un arranque
     * con Play aún cargando o sin red no debe destruir una sesión de pago válida.
     */
    internal suspend fun cleanupOrphanManagedSession() {
        subscriptionLinkMutex.withLock {
            val session = subscriptionRepository.sessionState.value
            val tokenAtStart = session.sessionToken ?: return
            val wasManagedActive = session.managedAiEnabled
            val query = billingManager.refreshAndAwaitSubscriptionQuery()
            if (!query.completed || query.pending) return
            // Una lista vacía de Play puede ser otra cuenta: no destruir una sesión que ya
            // estaba activa; el backend/verify decidirá y la UI ofrecerá vincular.
            if (query.purchase != null || billingManager.isAiSubscriptionActive.value ||
                wasManagedActive || session.hasActiveSubscription
            ) return
            // Relee justo antes de borrar: si un vínculo guardó otro token, no lo pisamos.
            if (subscriptionRepository.sessionState.value.sessionToken != tokenAtStart) return
            subscriptionRepository.signOutLocal()
            aiService.setManagedAiEnabled(false)
        }
    }

    /** Reintento con backoff; el mutex solo se retiene durante cada verificación, no al esperar. */
    internal suspend fun linkWithBackoff(
        purchase: com.gastos.domain.account.SubscriptionPurchase,
        delays: LongArray = LINK_RETRY_DELAYS
    ) {
        for ((index, wait) in delays.withIndex()) {
            if (wait > 0) delay(wait)
            // El expulsado no se reañade por backoff: solo la recuperación explícita de la
            // tarjeta (/session tras confirmar) puede devolverle el slot.
            if (subscriptionRepository.sessionState.value.deviceUnlinked) return
            val result = subscriptionLinkMutex.withLock {
                subscriptionRepository.verifyAiSubscription(purchase)
            }
            when (result) {
                is ApiResult.Success -> {
                    aiService.setManagedAiEnabled(true)
                    return
                }
                is ApiResult.Failure -> {
                    // Un dispositivo expulsado no se arregla reintentando /verify: la tarjeta
                    // ofrece la recuperación explícita por /session.
                    if (result.code == "SIN_CUENTA" ||
                        result.code == "DISPOSITIVO_NO_VINCULADO"
                    ) return
                    if (index == delays.lastIndex) {
                        // Sin vínculo tras agotar reintentos: persistir la degradación y avisar.
                        runBestEffort("Record subscription verification failure") {
                            subscriptionRepository.disableManaged(
                                "No se pudo verificar tu suscripción de IA con Google Play. " +
                                    "Vuelve a vincularla o sigue en modo manual.",
                                needsRelink = true
                            )
                        }
                        aiService.setManagedAiEnabled(false)
                        return
                    }
                }
            }
        }
    }

    /** Vínculo manual del botón «Vincular», serializado con el arranque y el backoff. */
    internal suspend fun linkOnce(
        purchase: com.gastos.domain.account.SubscriptionPurchase
    ): ApiResult<VerifiedSubscription> = subscriptionLinkMutex.withLock {
        val result = subscriptionRepository.verifyAiSubscription(purchase)
        if (result is ApiResult.Success) aiService.setManagedAiEnabled(true)
        result
    }

    private companion object {
        const val RENEWAL_RETRY_MS: Long = 30_000L
        val LINK_RETRY_DELAYS = longArrayOf(0L, 2_000L, 5_000L, 15_000L)
    }
}
