package com.gastos.feature.settings

import com.gastos.extension.runBestEffort
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountSubscriptionRepository
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.GoogleSessionSignOut
import com.gastos.repository.LocalDataCleaner
import javax.inject.Inject
import javax.inject.Singleton

sealed interface DeleteAccountResult {
    /** [localCleanupFailed] no invalida el borrado de la cuenta, pero debe avisarse. */
    data class Deleted(val localCleanupFailed: Boolean = false) : DeleteAccountResult
    data object ReauthRequired : DeleteAccountResult
    data object NotSignedIn : DeleteAccountResult
    data class Failed(val message: String) : DeleteAccountResult
}

/**
 * Orden obligatorio del borrado: `DELETE /v2/account` con `ok:true` → cerrar sesión y
 * limpiar el almacén de sesión → sellar Billing → borrar datos locales solo si el
 * usuario marcó la casilla → resellar Billing al final.
 *
 * Residual: si el proceso muere entre el barrido local y el sello final, Billing
 * puede quedar sin marcador. El sello temprano reduce la ventana, pero el propio
 * barrido también puede borrarlo; el siguiente inicio de sesión o compra rearma.
 */
@Singleton
class AccountDeletionCoordinator @Inject constructor(
    private val auth: AccountAuthRepository,
    private val api: FinAiApiClient,
    private val subscriptionRepository: AccountSubscriptionRepository,
    private val localDataCleaner: LocalDataCleaner,
    private val googleSessionSignOut: GoogleSessionSignOut,
    private val localStateCleaner: AccountLocalStateCleaner
) {

    suspend fun delete(deleteLocalData: Boolean): DeleteAccountResult {
        val idToken = auth.currentIdToken(forceRefresh = true)
            ?: return DeleteAccountResult.NotSignedIn
        return when (val result = api.deleteAccount(idToken)) {
            is ApiResult.Success -> {
                var cleanupFailed = false
                runCatching { auth.signOut() }.onFailure { cleanupFailed = true }
                runCatching { googleSessionSignOut.signOut() }.onFailure { cleanupFailed = true }
                runCatching { subscriptionRepository.signOutLocal() }.onFailure { cleanupFailed = true }
                // Decisión de producto: Wallet se apaga siempre, incluso si el usuario
                // conserva sus datos locales, porque la cuenta ya no existe.
                runCatching { localStateCleaner.clearWalletCapture() }
                    .onSuccess { if (!it) cleanupFailed = true }
                    .onFailure { cleanupFailed = true }
                if (deleteLocalData) {
                    // Sello temprano best-effort: cubre la ventana hasta el barrido.
                    // No sustituye al sello final, que es el que sobrevive al wipe.
                    runBestEffort("Write preliminary billing deletion flag") {
                        check(localStateCleaner.clearBillingState())
                    }
                    // El barrido local borra `finai_billing` (registro de prefs). El sello de
                    // Billing se escribe después para que el wipe no se lo lleve por delante.
                    // Si el barrido falla, se intenta el sello igualmente y se marca parcial.
                    runCatching { localDataCleaner.clearLocalData() }
                        .onFailure { cleanupFailed = true }
                    runCatching { localStateCleaner.clearBillingState() }
                        .onSuccess { if (!it) cleanupFailed = true }
                        .onFailure { cleanupFailed = true }
                }
                // Decisión de producto: sin la casilla de datos locales NO se sella Billing;
                // la cuenta se borra, pero el usuario conserva su estado de compra en el móvil.
                DeleteAccountResult.Deleted(cleanupFailed)
            }
            is ApiResult.Failure -> when {
                result.code == "REAUTH_REQUIRED" -> DeleteAccountResult.ReauthRequired
                result.httpStatus == 401 -> DeleteAccountResult.ReauthRequired
                else -> DeleteAccountResult.Failed(result.message)
            }
        }
    }

    /** Reintento tras reautenticación: el token nuevo ya lleva `auth_time` reciente. */
    suspend fun retryAfterReauth(deleteLocalData: Boolean): DeleteAccountResult =
        delete(deleteLocalData)
}
