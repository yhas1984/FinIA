package com.gastos.data.account

import android.content.Context
import com.gastos.domain.account.AccountAuthResult
import com.gastos.domain.account.AccountAuthState
import com.gastos.domain.account.AccountUser
import com.gastos.extension.runBestEffort
import com.gastos.repository.AccountAuthRepository
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Firebase Auth real. Si el build no trae `google-services.json`, [FirebaseAuth.getInstance]
 * lanza y la app queda en [AccountAuthState.Unavailable]: el uso gratuito y BYOK siguen igual.
 */
@Singleton
class FirebaseAccountAuthRepository @Inject constructor(
    @ApplicationContext context: Context
) : AccountAuthRepository {

    private val auth: FirebaseAuth? = runCatching { FirebaseAuth.getInstance() }.getOrNull()

    private val _state = MutableStateFlow(initialState())
    override val state: StateFlow<AccountAuthState> = _state.asStateFlow()

    override val isAvailable: Boolean
        get() = auth != null

    init {
        auth?.addAuthStateListener { firebaseAuth ->
            _state.value = firebaseAuth.currentUser?.toAccountUser()?.let { AccountAuthState.SignedIn(it) }
                ?: AccountAuthState.SignedOut
        }
    }

    override fun currentUser(): AccountUser? = auth?.currentUser?.toAccountUser()

    override suspend fun signInWithGoogle(idToken: String): AccountAuthResult =
        runAuth {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            val result = requireAuth().signInWithCredential(credential).awaitResult()
            result.user?.toAccountUser() ?: error("Firebase no devolvió el usuario.")
        }

    override suspend fun signInWithEmail(email: String, password: String): AccountAuthResult =
        runAuth {
            requireAuth().signInWithEmailAndPassword(email.trim(), password).awaitResult()
                .user?.toAccountUser() ?: error("Firebase no devolvió el usuario.")
        }

    override suspend fun signUpWithEmail(
        email: String,
        password: String,
        displayName: String?
    ): AccountAuthResult = runAuth {
        val result = requireAuth().createUserWithEmailAndPassword(email.trim(), password).awaitResult()
        val user = result.user ?: error("Firebase no devolvió el usuario.")
        if (!displayName.isNullOrBlank()) {
            runBestEffort("Update profile name") {
                user.updateProfile(
                    UserProfileChangeRequest.Builder().setDisplayName(displayName.trim()).build()
                ).awaitResult()
            }
        }
        user.toAccountUser()
    }

    override suspend fun sendPasswordReset(email: String): AccountAuthResult = try {
        requireAuth().sendPasswordResetEmail(email.trim()).awaitResult()
        AccountAuthResult.RequestAccepted
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        authFailure(error)
    }

    override suspend fun reauthenticateWithGoogle(idToken: String): AccountAuthResult = runAuth {
        val user = requireAuth().currentUser ?: error("No hay sesión que reautenticar.")
        user.reauthenticate(GoogleAuthProvider.getCredential(idToken, null)).awaitResult()
        user.toAccountUser()
    }

    override suspend fun reauthenticateWithPassword(password: String): AccountAuthResult = runAuth {
        val user = requireAuth().currentUser ?: error("No hay sesión que reautenticar.")
        val email = user.email ?: error("La cuenta no tiene correo.")
        user.reauthenticate(EmailAuthProvider.getCredential(email, password)).awaitResult()
        user.toAccountUser()
    }

    override suspend fun currentIdToken(forceRefresh: Boolean): String? = withContext(Dispatchers.IO) {
        val user = auth?.currentUser ?: return@withContext null
        runCatching {
            suspendCancellableCoroutine { continuation ->
                user.getIdToken(forceRefresh).addOnCompleteListener { task ->
                    if (continuation.isActive) {
                        continuation.resume(if (task.isSuccessful) task.result?.token else null)
                    }
                }
            }
        }.getOrNull()
    }

    override fun lastAuthenticationAt(): Long? =
        auth?.currentUser?.metadata?.lastSignInTimestamp?.takeIf { it > 0L }

    override suspend fun signOut() {
        withContext(Dispatchers.IO) { auth?.signOut() }
    }

    private fun requireAuth(): FirebaseAuth =
        auth ?: error("La cuenta no está disponible en este build.")

    private fun initialState(): AccountAuthState {
        val firebaseAuth = auth ?: return AccountAuthState.Unavailable
        return firebaseAuth.currentUser?.toAccountUser()?.let { AccountAuthState.SignedIn(it) }
            ?: AccountAuthState.SignedOut
    }

    private suspend fun runAuth(block: suspend () -> AccountUser): AccountAuthResult = try {
        AccountAuthResult.Success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        authFailure(error)
    }

    private fun authFailure(error: Exception): AccountAuthResult.Failure {
        val code = (error as? FirebaseAuthException)?.errorCode
        return AccountAuthResult.Failure(code, friendlyAuthMessage(code))
    }

    /** Anti-enumeración: nunca revelar si un correo existe o si la contraseña era la incorrecta. */
    private fun friendlyAuthMessage(code: String?): String = when (code) {
        "ERROR_INVALID_EMAIL" -> "El correo no tiene un formato válido."
        "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL", "ERROR_INVALID_LOGIN_CREDENTIALS",
        "ERROR_USER_NOT_FOUND" -> "Correo o contraseña incorrectos."
        "ERROR_EMAIL_ALREADY_IN_USE" -> "No se pudo crear la cuenta con esos datos. Prueba a entrar o recuperar la contraseña."
        "ERROR_WEAK_PASSWORD" -> "La contraseña es demasiado débil (mínimo 8 caracteres)."
        "ERROR_TOO_MANY_REQUESTS" -> "Demasiados intentos. Espera un momento y reinténtalo."
        "ERROR_NETWORK_REQUEST_FAILED" -> "Sin conexión. Revisa tu red e inténtalo de nuevo."
        "ERROR_REQUIRES_RECENT_LOGIN" -> "Vuelve a iniciar sesión para confirmar esta acción."
        "ERROR_OPERATION_NOT_ALLOWED" -> "Este método de acceso no está activado en Firebase."
        else -> "No se pudo completar la operación de cuenta. Inténtalo de nuevo."
    }
}

private fun FirebaseUser.toAccountUser(): AccountUser = AccountUser(
    uid = uid,
    email = email,
    displayName = displayName,
    providers = providerData.mapNotNull { it.providerId }
)

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        if (!continuation.isActive) return@addOnCompleteListener
        if (task.isSuccessful) {
            continuation.resume(task.result)
        } else {
            continuation.resumeWith(Result.failure(task.exception ?: IllegalStateException("Firebase task failed")))
        }
    }
}
