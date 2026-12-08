package com.gastos.feature.settings

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Google Sign-In con Credential Manager: la UI recibe el ID token y lo pasa a Firebase. */
object GoogleCredentialSignIn {

    suspend fun idToken(context: Context, serverClientId: String): Result<String> =
        withContext(Dispatchers.Main) {
            if (serverClientId.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Google no está configurado en este build.")
                )
            }
            val token = try {
                val nonce = java.util.UUID.randomUUID().toString()
                val credentialManager = CredentialManager.create(context)
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(
                        GetGoogleIdOption.Builder()
                            .setServerClientId(serverClientId)
                            .setNonce(nonce)
                            .setFilterByAuthorizedAccounts(false)
                            .setAutoSelectEnabled(false)
                            .build()
                    )
                    .build()
                val response = credentialManager.getCredential(context, request)
                val credential = response.credential
                if (credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    GoogleIdTokenCredential.createFrom(credential.data).idToken
                } else {
                    error("Google no devolvió un ID token.")
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                return@withContext Result.failure(error)
            }
            Result.success(token)
        }
}
