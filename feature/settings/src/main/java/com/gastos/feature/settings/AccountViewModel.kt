package com.gastos.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gastos.domain.account.AccountAuthResult
import com.gastos.domain.account.AccountAuthState
import com.gastos.domain.account.AccountProfileType
import com.gastos.domain.account.AccountSessionState
import com.gastos.feature.ai.AIService
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountSubscriptionRepository
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AccountUiState(
    val authState: AccountAuthState = AccountAuthState.SignedOut,
    val session: AccountSessionState = AccountSessionState(),
    val isBusy: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val reauthRequired: Boolean = false,
    val accountDeleted: Boolean = false,
    val isPremium: Boolean = false,
    val playSubscriptionActive: Boolean = false,
    val linkError: String? = null,
    val googleConfigured: Boolean = BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()
) {
    val isSignedIn: Boolean get() = authState is AccountAuthState.SignedIn
    val email: String? get() = (authState as? AccountAuthState.SignedIn)?.user?.email
}

/** Mensaje de éxito del borrado; nunca afirma un borrado total si la limpieza local falló. */
internal fun deletionSuccessMessage(localCleanupFailed: Boolean, deletedLocalData: Boolean): String = when {
    localCleanupFailed ->
        "Cuenta eliminada, pero no se pudieron borrar todos los datos locales. Revisa Ajustes o reinstala."
    deletedLocalData -> "Cuenta eliminada y datos de este móvil borrados."
    else -> "Cuenta eliminada. Tus datos locales se conservan en este móvil."
}

@HiltViewModel
class AccountViewModel @Inject constructor(
    private val auth: AccountAuthRepository,
    private val subscriptionRepository: AccountSubscriptionRepository,
    private val deletion: AccountDeletionCoordinator,
    private val api: FinAiApiClient,
    private val settingsRepository: SettingsRepository,
    private val billingManager: BillingManager,
    private val coordinator: AccountCoordinator,
    private val aiService: AIService
) : ViewModel() {

    private val _uiState = MutableStateFlow(AccountUiState())
    val uiState: StateFlow<AccountUiState> = _uiState.asStateFlow()

    private var pendingDeleteLocalData = false

    init {
        coordinator.ensureStarted()
        viewModelScope.launch {
            auth.state.collect { state ->
                _uiState.update { it.copy(authState = state) }
            }
        }
        viewModelScope.launch {
            subscriptionRepository.sessionState.collect { session ->
                _uiState.update { it.copy(session = session) }
            }
        }
        viewModelScope.launch {
            billingManager.isPremium.collect { isPremium ->
                _uiState.update { it.copy(isPremium = isPremium) }
            }
        }
        viewModelScope.launch {
            billingManager.isAiSubscriptionActive.collect { active ->
                _uiState.update { it.copy(playSubscriptionActive = active) }
            }
        }
        viewModelScope.launch {
            subscriptionRepository.linkState.collect { link ->
                _uiState.update { it.copy(linkError = link.error) }
            }
        }
    }

    fun refreshSubscription() = launchBusy {
        when (val result = subscriptionRepository.refreshStatus()) {
            is ApiResult.Success -> message("Estado de la suscripción actualizado.")
            is ApiResult.Failure -> error(result.message)
        }
    }

    /** Botón manual para vincular la compra que Play ya tiene en este dispositivo. */
    fun linkSubscription() = launchBusy {
        subscriptionRepository.clearLinkError()
        val purchase = billingManager.refreshAndAwaitPurchase()
        if (purchase == null) {
            // Sin compra local (reinstalación u otro móvil) la cuenta puede seguir teniendo
            // la suscripción: /session aplica la LRU y recupera la sesión de este dispositivo.
            when (val result = subscriptionRepository.refreshStatus()) {
                is ApiResult.Success -> message("Suscripción de IA recuperada en este móvil.")
                is ApiResult.Failure -> error(result.message)
            }
            return@launchBusy
        }
        when (val result = coordinator.linkOnce(purchase)) {
            is ApiResult.Success -> message("Suscripción de IA vinculada a tu cuenta.")
            is ApiResult.Failure -> error(result.message)
        }
    }

    /**
     * Recuperación explícita del slot perdido. Solo debe llamarse tras la confirmación del
     * usuario: `/session` sustituye al dispositivo que llevaba más tiempo sin usarse.
     */
    fun recoverDeviceSlot() = launchBusy {
        when (val result = subscriptionRepository.recoverDeviceSlot()) {
            is ApiResult.Success -> message("Este móvil vuelve a tener la IA Incluida.")
            is ApiResult.Failure -> error(result.message)
        }
    }

    fun clearLinkError() {
        viewModelScope.launch { subscriptionRepository.clearLinkError() }
    }

    fun syncProfileNow() = launchBusy {
        val idToken = auth.currentIdToken(forceRefresh = false)
        if (idToken == null) {
            error("Inicia sesión para sincronizar tu perfil.")
            return@launchBusy
        }
        val settings = settingsRepository.settings.first()
        val type = AccountProfileType.fromSettingsMode(settings.userProfileMode?.name)
        if (type == null) {
            error("Elige Particular o Autónomo antes de sincronizar el perfil.")
            return@launchBusy
        }
        when (val result = api.updateProfile(idToken, type)) {
            is ApiResult.Success -> message("Perfil sincronizado con la nube.")
            is ApiResult.Failure -> error(result.message)
        }
    }

    fun signInWithGoogle(context: Context) = launchBusy {
        GoogleCredentialSignIn.idToken(context, BuildConfig.GOOGLE_WEB_CLIENT_ID)
            .onFailure { error(it.message ?: "No se pudo abrir Google.") }
            .onSuccess { token -> completeAuth(auth.signInWithGoogle(token)) }
    }

    fun signInWithEmail(email: String, password: String) = launchBusy {
        completeAuth(auth.signInWithEmail(email, password))
    }

    fun signUpWithEmail(email: String, password: String, displayName: String?) = launchBusy {
        completeAuth(auth.signUpWithEmail(email, password, displayName))
    }

    fun sendPasswordReset(email: String) = launchBusy {
        when (val result = auth.sendPasswordReset(email)) {
            AccountAuthResult.RequestAccepted,
            is AccountAuthResult.Success -> message("Te hemos enviado un correo para restablecer la contraseña.")
            is AccountAuthResult.Failure -> error(result.message)
        }
    }

    fun signOut() = launchBusy {
        auth.signOut()
        subscriptionRepository.signOutLocal()
        aiService.setManagedAiEnabled(false)
        message("Sesión cerrada. Tus datos locales siguen en este móvil.")
    }

    fun linkLegacyPro() = launchBusy {
        val token = billingManager.premiumPurchaseToken.value
        if (token == null) {
            error("No encontramos una compra Pro que vincular en este móvil.")
            return@launchBusy
        }
        when (val result = subscriptionRepository.linkLegacyPremium(token)) {
            is ApiResult.Success -> message("Pro vinculado a tu cuenta. Podrás restaurarlo en otro móvil.")
            is ApiResult.Failure -> error(result.message)
        }
    }

    fun deleteAccount(deleteLocalData: Boolean) = launchBusy {
        pendingDeleteLocalData = deleteLocalData
        handleDeletion(deletion.delete(deleteLocalData))
    }

    fun reauthenticateWithGoogle(context: Context) = launchBusy {
        GoogleCredentialSignIn.idToken(context, BuildConfig.GOOGLE_WEB_CLIENT_ID)
            .onFailure { error(it.message ?: "No se pudo abrir Google.") }
            .onSuccess { token -> completeReauth(auth.reauthenticateWithGoogle(token)) }
    }

    fun reauthenticateWithPassword(password: String) = launchBusy {
        completeReauth(auth.reauthenticateWithPassword(password))
    }

    fun dismissReauth() {
        _uiState.update { it.copy(reauthRequired = false) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null, error = null) }
    }

    fun consumeAccountDeleted() {
        _uiState.update { it.copy(accountDeleted = false) }
    }

    private suspend fun completeAuth(result: AccountAuthResult) {
        when (result) {
            is AccountAuthResult.Success -> {
                // Un inicio de sesión nuevo rearma Billing si la cuenta anterior se borró.
                billingManager.onAccountSignedIn()
                // El perfil se sincroniza en segundo plano (AccountCoordinator); no bloquear
                // la compra ni afirmar que se guardó si el PUT aún no ha terminado.
                _uiState.update {
                    it.copy(
                        authState = auth.state.value,
                        error = null,
                        message = "Sesión iniciada. Tus movimientos siguen en este móvil."
                    )
                }
            }
            AccountAuthResult.RequestAccepted -> Unit
            is AccountAuthResult.Failure -> error(result.message)
        }
    }

    private suspend fun completeReauth(result: AccountAuthResult) {
        when (result) {
            is AccountAuthResult.Success -> {
                _uiState.update { it.copy(reauthRequired = false, error = null) }
                val retry = deletion.retryAfterReauth(pendingDeleteLocalData)
                handleDeletion(retry)
            }
            AccountAuthResult.RequestAccepted -> Unit
            is AccountAuthResult.Failure -> _uiState.update {
                it.copy(isBusy = false, error = result.message)
            }
        }
    }

    private suspend fun handleDeletion(result: DeleteAccountResult) {
        when (result) {
            is DeleteAccountResult.Deleted -> {
                aiService.setManagedAiEnabled(false)
                _uiState.update {
                    it.copy(
                        accountDeleted = true,
                        reauthRequired = false,
                        message = deletionSuccessMessage(
                            localCleanupFailed = result.localCleanupFailed,
                            deletedLocalData = pendingDeleteLocalData
                        )
                    )
                }
            }
            DeleteAccountResult.ReauthRequired -> _uiState.update {
                it.copy(
                    reauthRequired = true,
                    message = "Por seguridad, vuelve a iniciar sesión para confirmar el borrado."
                )
            }
            DeleteAccountResult.NotSignedIn -> error("Inicia sesión para eliminar tu cuenta.")
            is DeleteAccountResult.Failed -> error(result.message)
        }
    }

    private suspend fun message(text: String) {
        _uiState.update { it.copy(isBusy = false, message = text, error = null) }
    }

    private suspend fun error(text: String) {
        _uiState.update { it.copy(isBusy = false, error = text) }
    }

    private fun launchBusy(block: suspend () -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, message = null, error = null) }
            try {
                block()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update { state ->
                    state.copy(isBusy = false, error = error.message ?: "No se pudo completar la operación.")
                }
            } finally {
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }
}
