package com.gastos.repository

import com.gastos.domain.account.AccountAuthResult
import com.gastos.domain.account.AccountAuthState
import com.gastos.domain.account.AccountUser
import kotlinx.coroutines.flow.StateFlow

/**
 * Autenticación de cuenta (Firebase Auth). Google llega como ID token desde Credential Manager
 * en la capa de UI; este repositorio nunca abre pantallas ni conoce Activity.
 */
interface AccountAuthRepository {

    /** `Unavailable` si Firebase no está inicializado (build sin google-services.json). */
    val state: StateFlow<AccountAuthState>

    val isAvailable: Boolean

    fun currentUser(): AccountUser?

    suspend fun signInWithGoogle(idToken: String): AccountAuthResult

    suspend fun signInWithEmail(email: String, password: String): AccountAuthResult

    suspend fun signUpWithEmail(email: String, password: String, displayName: String?): AccountAuthResult

    suspend fun sendPasswordReset(email: String): AccountAuthResult

    /** Reautenticación para `DELETE /v2/account` (auth_time < 5 min). */
    suspend fun reauthenticateWithGoogle(idToken: String): AccountAuthResult

    suspend fun reauthenticateWithPassword(password: String): AccountAuthResult

    suspend fun currentIdToken(forceRefresh: Boolean = false): String?

    /** Momento del último login/reauth en milisegundos, si Firebase lo expone. */
    fun lastAuthenticationAt(): Long?

    suspend fun signOut()
}
