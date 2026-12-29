package com.gastos.feature.settings

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gastos.feature.ai.AIService
import com.gastos.repository.ExchangeRateProvider
import com.gastos.repository.FloatingButtonPosition
import com.android.billingclient.api.ProductDetails
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Resultado de validar la API key. */
sealed class ApiKeyValidation {
    data object None : ApiKeyValidation()
    data object Valid : ApiKeyValidation()
    data class Invalid(val message: String) : ApiKeyValidation()
    data class Unavailable(val message: String) : ApiKeyValidation()
    data object StorageError : ApiKeyValidation()
}

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val isLoading: Boolean = true,
    val error: String? = null,
    val isApiKeyValidating: Boolean = false,
    val apiKeyValidation: ApiKeyValidation = ApiKeyValidation.None,
    val isPremium: Boolean = false,
    val hasLifetimePro: Boolean = false,
    /** Compra guardada en este móvil aunque su verificación haya caducado. */
    val hasStoredLifetimePro: Boolean = false,
    /** Play ya respondió si hay compra; hasta entonces no se ofrece comprar. */
    val isPurchaseStateKnown: Boolean = false,
    val productDetails: ProductDetails? = null,
    val isBillingConnecting: Boolean = false,
    val isPriceLoading: Boolean = true,
    val purchaseError: String? = null,
    val hasPendingPurchase: Boolean = false,
    /** Pendiente de la suscripción IA, independiente del pago único. */
    val hasAiPendingPurchase: Boolean = false,
    val billingNotice: String? = null,
    val isDebug: Boolean = false,
    val ratesAsOf: Long? = null,
    val ratesCount: Int = 0,
    val isRefreshingRates: Boolean = false,
    val floatingButtonPositions: Map<String, FloatingButtonPosition> = emptyMap(),
    val isAiIncludedEnabled: Boolean = false,
    val aiPlanOffers: List<AiPlanOffer> = emptyList(),
    val isAiSubscriptionActive: Boolean = false,
    val showPostExportPaywall: Boolean = false
) {
    val formattedProPrice: String?
        get() = productDetails?.oneTimePurchaseOfferDetails?.formattedPrice
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val aiService: AIService,
    private val billingManager: BillingManager,
    private val exchangeRateProvider: ExchangeRateProvider,
    private val dailyReminderScheduler: DailyReminderScheduler,
    private val aiIncludedFeatureFlag: com.gastos.domain.onboarding.AiIncludedFeatureFlag =
        com.gastos.domain.onboarding.DefaultAiIncludedFeatureFlag
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()
    private var isForeground: Boolean = false
    private val apiKeySession = ApiKeyValidationSession(viewModelScope, aiService::validateApiKey,
        settingsRepository::updateGeminiApiKey) { validating, result ->
        _uiState.update { it.copy(isApiKeyValidating = validating, apiKeyValidation = result) }
    }

    init {
        _uiState.update {
            it.copy(
                isDebug = billingManager.isDebugBuild,
                isAiIncludedEnabled = aiIncludedFeatureFlag.isEnabled
            )
        }
        viewModelScope.launch {
            settingsRepository.migrateAssistantFabOnboarding()
            loadSettings()
        }
        observeBilling()
        observeSubscriptionCatalog()
        observeRates()
        observeFloatingButtonPositions()
    }

    /** Estado de las tasas de cambio para la tarjeta de Ajustes. */
    private fun observeRates() {
        viewModelScope.launch {
            exchangeRateProvider.rates.collect { rates ->
                _uiState.update {
                    it.copy(ratesCount = rates.size, ratesAsOf = exchangeRateProvider.lastUpdated.value)
                }
            }
        }
        viewModelScope.launch {
            exchangeRateProvider.lastUpdated.collect { asOf ->
                _uiState.update { it.copy(ratesAsOf = asOf) }
            }
        }
    }

    private fun observeFloatingButtonPositions() {
        viewModelScope.launch {
            settingsRepository.floatingButtonPositions.collect { positions ->
                _uiState.update { it.copy(floatingButtonPositions = positions) }
            }
        }
    }

    /** Refresca las tasas de cambio desde la API. */
    fun refreshRates() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingRates = true) }
            exchangeRateProvider.refresh()
            _uiState.update {
                it.copy(
                    isRefreshingRates = false,
                    ratesAsOf = exchangeRateProvider.lastUpdated.value,
                    ratesCount = exchangeRateProvider.rates.value.size
                )
            }
        }
    }

    private fun loadSettings() {
        viewModelScope.launch {
            // Refresca el UI con cada cambio de settings...
            settingsRepository.settings.collect { settings ->
                val isPro = billingManager.isPremium.value
                _uiState.update {
                    it.copy(
                        settings = settings.copy(isPro = isPro),
                        isLoading = false,
                        showPostExportPaywall = it.showPostExportPaywall ||
                            (isForeground && settings.pendingPaywall && !settings.paywallShown && !isPro)
                    )
                }
            }
        }

        // ...pero solo reconfigura el modelo cuando cambian la API key o las
        // instrucciones (no al tocar moneda, tema, etc.), evitando reiniciar
        // la memoria conversacional innecesariamente.
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.geminiApiKey to it.systemInstructions }
                .distinctUntilChanged()
                .collect { (apiKey, instructions) ->
                    aiService.configureGemini(apiKey, instructions)
                }
        }
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.defaultCountry }
                .distinctUntilChanged()
                .collect(aiService::setFiscalCountry)
        }
    }

    /** Observa el estado de Premium y los detalles de producto de BillingManager. */
    private fun observeBilling() {
        viewModelScope.launch {
            billingManager.isPremium.collect { premium ->
                // Aplica los límites de IA según el estado premium.
                aiService.setPremiumLimits(premium)
                _uiState.update {
                    it.copy(
                        isPremium = premium,
                        settings = it.settings.copy(isPro = premium)
                    )
                }
            }
        }
        viewModelScope.launch {
            billingManager.hasLifetimePro.collect { lifetime ->
                _uiState.update { it.copy(hasLifetimePro = lifetime) }
            }
        }
        viewModelScope.launch {
            billingManager.hasStoredLifetimePro.collect { stored ->
                _uiState.update { it.copy(hasStoredLifetimePro = stored) }
            }
        }
        viewModelScope.launch {
            billingManager.isPurchaseStateKnown.collect { known ->
                _uiState.update { it.copy(isPurchaseStateKnown = known) }
            }
        }
        viewModelScope.launch {
            billingManager.productDetails.collect { details ->
                _uiState.update { it.copy(productDetails = details) }
            }
        }
        viewModelScope.launch {
            billingManager.isConnecting.collect { connecting ->
                _uiState.update { it.copy(isBillingConnecting = connecting) }
            }
        }
        viewModelScope.launch {
            billingManager.isPriceLoading.collect { loading ->
                _uiState.update { it.copy(isPriceLoading = loading) }
            }
        }
        viewModelScope.launch {
            billingManager.purchaseError.collect { err ->
                _uiState.update { it.copy(purchaseError = err) }
            }
        }
        viewModelScope.launch {
            billingManager.hasPendingPurchase.collect { hasPending ->
                _uiState.update { it.copy(hasPendingPurchase = hasPending) }
            }
        }
        viewModelScope.launch {
            billingManager.hasAiPendingPurchase.collect { hasPending ->
                _uiState.update { it.copy(hasAiPendingPurchase = hasPending) }
            }
        }
        viewModelScope.launch {
            billingManager.billingNotice.collect { notice ->
                _uiState.update { it.copy(billingNotice = notice) }
            }
        }
    }

    // ---------------- API key ----------------

    /**
     * Valida la API key con una petición de prueba antes de guardarla.
     * Guarda únicamente una comprobación válida vigente. Los fallos de cuota o
     * disponibilidad conservan la configuración anterior y permiten reintentar.
     */
    fun updateGeminiApiKey(apiKey: String) {
        apiKeySession.submit(apiKey)
    }

    /** Persiste el consentimiento antes de validar la clave (gate B1 en AIService). */
    fun activateGeminiKey(apiKey: String) {
        viewModelScope.launch {
            settingsRepository.setConsent(true)
            apiKeySession.submit(apiKey)
        }
    }

    fun saveProWaitlistEmail(email: String) {
        viewModelScope.launch { settingsRepository.updateProWaitlistEmail(email) }
    }

    fun withdrawGeminiConsent() {
        viewModelScope.launch { settingsRepository.setConsent(false) }
    }

    fun resetApiKeyValidation() {
        apiKeySession.reset()
    }

    fun clearGeminiApiKey() {
        viewModelScope.launch { settingsRepository.setConsent(false) }
        apiKeySession.clear()
    }

    fun updateSystemInstructions(instructions: String) {
        viewModelScope.launch {
            settingsRepository.updateSystemInstructions(instructions)
        }
    }

    // ---------------- Preferencias generales ----------------

    fun updateDefaultCurrency(currency: String) {
        viewModelScope.launch { settingsRepository.updateDefaultCurrency(currency) }
    }

    fun updateDefaultCountry(country: String) {
        if (country !in java.util.Locale.getISOCountries()) return
        viewModelScope.launch { settingsRepository.updateDefaultCountry(country) }
    }

    fun updatePlayCountry(country: String?) {
        viewModelScope.launch { settingsRepository.updatePlayCountry(country) }
    }

    fun updateDarkMode(mode: String) {
        viewModelScope.launch { settingsRepository.updateDarkMode(mode) }
    }

    fun updateRemindersEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateRemindersEnabled(enabled)
            dailyReminderScheduler.reconcile()
        }
    }

    fun updateRemindersPerDay(count: Int) {
        viewModelScope.launch {
            settingsRepository.updateRemindersPerDay(count)
            dailyReminderScheduler.reconcile()
        }
    }

    fun updateFloatingButtonPosition(id: String, position: FloatingButtonPosition) {
        val normalized = position.normalized()
        _uiState.update {
            it.copy(floatingButtonPositions = it.floatingButtonPositions + (id to normalized))
        }
        viewModelScope.launch {
            settingsRepository.updateFloatingButtonPosition(id, normalized)
        }
    }

    fun resetFloatingButtonPositions() {
        _uiState.update { it.copy(floatingButtonPositions = emptyMap()) }
        viewModelScope.launch {
            settingsRepository.replaceFloatingButtonPositions(emptyMap())
        }
    }

    // ---------------- Premium / Billing ----------------

    /** Inicia el flujo de compra de Premium desde una Activity. */
    fun purchasePremium(activity: Activity) {
        billingManager.clearError()
        billingManager.launchBillingFlow(activity)
    }

    /** Inicia la suscripción IA `finai_ai_150` con el plan base elegido. */
    fun purchaseAiSubscription(activity: Activity, basePlanId: String) {
        billingManager.clearError()
        billingManager.launchSubscriptionFlow(activity, basePlanId)
    }

    private fun observeSubscriptionCatalog() {
        viewModelScope.launch {
            billingManager.aiPlanOffers.collect { offers ->
                _uiState.update { it.copy(aiPlanOffers = offers) }
            }
        }
        viewModelScope.launch {
            billingManager.isAiSubscriptionActive.collect { active ->
                _uiState.update { it.copy(isAiSubscriptionActive = active) }
            }
        }
    }

    /** Reintenta la conexión con Play Billing y refresca compras. */
    fun restorePremiumPurchase() {
        billingManager.clearError()
        billingManager.restorePremiumPurchase()
    }

    fun refreshBilling() {
        billingManager.clearError()
        billingManager.refreshNow(force = true)
    }

    fun onAppResumed() {
        isForeground = true
        billingManager.onAppResumed()
        val state = _uiState.value
        if (state.settings.pendingPaywall && !state.settings.paywallShown && !state.isPremium) {
            _uiState.update { it.copy(showPostExportPaywall = true) }
        }
    }

    fun onAppPaused() {
        isForeground = false
    }

    fun dismissPostExportPaywall() {
        _uiState.update { it.copy(showPostExportPaywall = false) }
        viewModelScope.launch { settingsRepository.markPaywallShown() }
    }

    fun markOnboardingSeen() {
        viewModelScope.launch { settingsRepository.markOnboardingSeen() }
    }

    fun markAssistantFabOnboardingSeen() {
        viewModelScope.launch { settingsRepository.markAssistantFabOnboardingSeen() }
    }

    fun markFirstExpenseSavedShown() {
        viewModelScope.launch { settingsRepository.markFirstExpenseSavedShown() }
    }

    fun markFirstIncomeSavedShown() {
        viewModelScope.launch { settingsRepository.markFirstIncomeSavedShown() }
    }

    fun setPendingPaywall(pending: Boolean) {
        viewModelScope.launch { settingsRepository.setPendingPaywall(pending) }
    }

    fun startSpace(mode: com.gastos.domain.model.UserProfileMode, country: String, currency: String, businessName: String?) {
        viewModelScope.launch { settingsRepository.startSpace(mode, country, currency, businessName) }
    }

    fun saveBudget(currency: String, amount: Double?) {
        viewModelScope.launch { settingsRepository.saveBudget(currency, amount) }
    }

    suspend fun openOtherSpace(businessName: String?) = settingsRepository.openOtherSpace(businessName)

    fun renameBusiness(name: String) {
        viewModelScope.launch { settingsRepository.renameBusiness(name) }
    }

    fun updateUserProfileMode(mode: com.gastos.domain.model.UserProfileMode) {
        viewModelScope.launch { settingsRepository.updateUserProfileMode(mode) }
    }

    fun saveFiscalSetup(setup: com.gastos.domain.model.SpanishFiscalSetup) {
        viewModelScope.launch {
            settingsRepository.saveFiscalSetup(setup.copy(confirmedAt = System.currentTimeMillis()))
        }
    }

    fun updateProfileMode(mode: com.gastos.domain.model.ProfileMode) {
        viewModelScope.launch { settingsRepository.updateProfileMode(mode) }
    }

    fun updateCalendarRowEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateCalendarRowEnabled(enabled) }
    }

    fun clearPurchaseError() {
        billingManager.clearError()
    }

    /** SOLO debug: fuerza el estado Premium para probar funciones de pago. */
    fun debugSetPremium(value: Boolean) {
        billingManager.debugSetPremium(value)
    }
}
