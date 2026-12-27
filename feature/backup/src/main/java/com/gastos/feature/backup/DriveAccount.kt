package com.gastos.feature.backup

import android.accounts.Account
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.api.client.http.GenericUrl
import com.google.api.client.http.HttpTransport
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.services.drive.DriveScopes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Local selection only. GoogleAccountCredential obtains fresh access tokens for each service. */
data class DriveAccount(val id: String, val email: String) {
    init {
        require(id.isNotBlank() && email.isNotBlank())
    }

    val account: Account get() = Account(email, "com.google")
}

internal val driveScopes = listOf(DriveScopes.DRIVE_FILE, DriveScopes.DRIVE_APPDATA)

@Serializable
private data class GoogleUserInfo(
    val sub: String,
    val email: String,
    @SerialName("email_verified") val emailVerified: Boolean
)

private val userInfoJson = Json { ignoreUnknownKeys = true }

internal suspend fun AuthorizationResult.driveAccount(
    transport: HttpTransport = NetHttpTransport()
): DriveAccount {
    check(!hasResolution() && grantedScopes.containsAll(driveScopes))
    val token = checkNotNull(accessToken?.takeIf(String::isNotBlank))
    // Resolve the identity with the same grant, never with the default account on the device.
    return runInterruptible(Dispatchers.IO) {
        val request = transport.createRequestFactory()
            .buildGetRequest(GenericUrl("https://www.googleapis.com/oauth2/v3/userinfo"))
            .setLoggingEnabled(false)
            .setCurlLoggingEnabled(false)
            .setFollowRedirects(false)
            .setConnectTimeout(15_000)
            .setReadTimeout(15_000)
        request.headers.authorization = "Bearer $token"
        val response = request.execute()
        try {
            val user = userInfoJson.decodeFromString<GoogleUserInfo>(response.parseAsString())
            check(user.emailVerified)
            DriveAccount(user.sub, user.email)
        } finally {
            response.disconnect()
        }
    }
}
