package com.gastos.feature.settings

import com.gastos.domain.account.AccountAuthState
import com.gastos.domain.account.AccountProfileType
import com.gastos.feature.ai.AIService
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountPurchaseProvider
import com.gastos.repository.AccountSubscriptionRepository
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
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
import javax.inject.Inject
import javax.inject.Singleton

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

    fun ensureStarted() {
        if (started) return
        started = true
        scope.launch {
            auth.state.collectLatest { state ->
                when (state) {
                    is AccountAuthState.SignedIn -> {
                        syncProfile()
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

    /**
     * Si queda un `session_token` persistido pero Play ya no conserva la suscripción,
     * no se mantiene una sesión gestionada huérfana hasta que llegue un 403.
     */
    internal suspend fun cleanupOrphanManagedSession() {
        val session = subscriptionRepository.sessionState.value
        if (session.sessionToken != null && !billingManager.isAiSubscriptionActive.value) {
            subscriptionRepository.signOutLocal()
            aiService.setManagedAiEnabled(false)
        }
    }

    /** Reintento con backoff; un fallo transitorio no desactiva la IA ni borra la sesión. */
    internal suspend fun linkWithBackoff(
        purchase: com.gastos.domain.account.SubscriptionPurchase,
        delays: LongArray = LINK_RETRY_DELAYS
    ) {
        for ((index, wait) in delays.withIndex()) {
            if (wait > 0) delay(wait)
            when (val result = subscriptionRepository.verifyAiSubscription(purchase)) {
                is ApiResult.Success -> {
                    aiService.setManagedAiEnabled(true)
                    return
                }
                is ApiResult.Failure -> {
                    if (result.code == "SIN_CUENTA") return
                    if (index == delays.lastIndex) {
                        // Sin vínculo tras agotar reintentos: no mantener la IA gestionada activa.
                        aiService.setManagedAiEnabled(false)
                        return
                    }
                }
            }
        }
    }

    private companion object {
        val LINK_RETRY_DELAYS = longArrayOf(0L, 2_000L, 5_000L, 15_000L)
    }
}
