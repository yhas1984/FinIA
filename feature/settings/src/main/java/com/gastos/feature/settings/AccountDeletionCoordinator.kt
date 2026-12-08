package com.gastos.feature.settings

import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.LocalDataCleaner
import javax.inject.Inject
import javax.inject.Singleton

sealed interface DeleteAccountResult {
    data object Deleted : DeleteAccountResult
    data object ReauthRequired : DeleteAccountResult
    data object NotSignedIn : DeleteAccountResult
    data class Failed(val message: String) : DeleteAccountResult
}

/**
 * Orden obligatorio del borrado: `DELETE /v2/account` → 200 → cerrar sesión local →
 * borrar Room solo si el usuario marcó la casilla (desmarcada por defecto).
 */
@Singleton
class AccountDeletionCoordinator @Inject constructor(
    private val auth: AccountAuthRepository,
    private val api: FinAiApiClient,
    private val localDataCleaner: LocalDataCleaner
) {

    suspend fun delete(deleteLocalData: Boolean): DeleteAccountResult {
        val idToken = auth.currentIdToken(forceRefresh = true)
            ?: return DeleteAccountResult.NotSignedIn
        return when (val result = api.deleteAccount(idToken)) {
            is ApiResult.Success -> {
                auth.signOut()
                if (deleteLocalData) localDataCleaner.clearLocalData()
                DeleteAccountResult.Deleted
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
