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
    private val aiService: AIService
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
                    when (subscriptionRepository.verifyAiSubscription(purchase)) {
                        is ApiResult.Success -> aiService.setManagedAiEnabled(true)
                        is ApiResult.Failure -> aiService.setManagedAiEnabled(false)
                    }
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
        val type = AccountProfileType.fromSettingsMode(settings.userProfileMode?.name)
        api.updateProfile(idToken, type)
    }

    private suspend fun verifyPendingPurchases() {
        purchases.aiSubscriptionPurchase.value?.let { purchase ->
            when (subscriptionRepository.verifyAiSubscription(purchase)) {
                is ApiResult.Success -> aiService.setManagedAiEnabled(true)
                is ApiResult.Failure -> Unit
            }
        }
        purchases.premiumPurchaseToken.value?.let { token ->
            subscriptionRepository.linkLegacyPremium(token)
        }
    }
}
