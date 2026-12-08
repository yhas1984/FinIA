package com.gastos.feature.settings

import com.gastos.domain.account.AccountAuthResult
import com.gastos.domain.account.AccountAuthState
import com.gastos.domain.account.AccountProfileType
import com.gastos.domain.account.AccountUser
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountProfile
import com.gastos.repository.AiChatRequest
import com.gastos.repository.AiFile
import com.gastos.repository.AiProxyResponse
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.LocalDataCleaner
import com.gastos.repository.SubscriptionStatus
import com.gastos.repository.VerifiedSubscription
import com.gastos.repository.VerifySubscriptionRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountDeletionCoordinatorTest {

    private val user = AccountUser("uid-1", "user@example.com", null, listOf("password"))

    private class FakeAuth : AccountAuthRepository {
        override val state = MutableStateFlow<AccountAuthState>(AccountAuthState.SignedOut)
        override val isAvailable = true
        var signedOut = 0
        override fun currentUser(): AccountUser? = null
        override suspend fun signInWithGoogle(idToken: String) = AccountAuthResult.Failure(null, "no")
        override suspend fun signInWithEmail(email: String, password: String) = AccountAuthResult.Failure(null, "no")
        override suspend fun signUpWithEmail(email: String, password: String, displayName: String?) =
            AccountAuthResult.Failure(null, "no")
        override suspend fun sendPasswordReset(email: String) = AccountAuthResult.Failure(null, "no")
        override suspend fun reauthenticateWithGoogle(idToken: String) = AccountAuthResult.Failure(null, "no")
        override suspend fun reauthenticateWithPassword(password: String) = AccountAuthResult.Failure(null, "no")
        override suspend fun currentIdToken(forceRefresh: Boolean): String = "id-token"
        override fun lastAuthenticationAt(): Long? = null
        override suspend fun signOut() { signedOut++ }
    }

    private class FakeApi(var deleteResult: ApiResult<Unit>) : FinAiApiClient {
        var deleteCalls = 0
        override suspend fun getProfile(idToken: String): ApiResult<AccountProfile> = error("not used")
        override suspend fun updateProfile(idToken: String, profileType: AccountProfileType): ApiResult<AccountProfile> = error("not used")
        override suspend fun deleteAccount(idToken: String): ApiResult<Unit> {
            deleteCalls++
            return deleteResult
        }
        override suspend fun verifySubscription(idToken: String, request: VerifySubscriptionRequest): ApiResult<VerifiedSubscription> = error("not used")
        override suspend fun subscriptionStatus(sessionToken: String, refresh: Boolean, purchaseToken: String?): ApiResult<SubscriptionStatus> = error("not used")
        override suspend fun chat(sessionToken: String, request: AiChatRequest): ApiResult<AiProxyResponse> = error("not used")
        override suspend fun ocr(sessionToken: String, file: AiFile, metadataJson: String): ApiResult<AiProxyResponse> = error("not used")
    }

    private class FakeCleaner : LocalDataCleaner {
        var cleared = 0
        override suspend fun clearLocalData() { cleared++ }
    }

    @Test
    fun `reauth required keeps account and local data untouched`() = runBlocking {
        val auth = FakeAuth()
        val cleaner = FakeCleaner()
        val api = FakeApi(ApiResult.Failure(401, "REAUTH_REQUIRED", "Vuelve a iniciar sesión"))
        val coordinator = AccountDeletionCoordinator(auth, api, cleaner)

        val result = coordinator.delete(deleteLocalData = true)

        assertEquals(DeleteAccountResult.ReauthRequired, result)
        assertEquals(0, auth.signedOut)
        assertEquals(0, cleaner.cleared)
        assertEquals(1, api.deleteCalls)
    }

    @Test
    fun `delete account keeps Room data when checkbox is unchecked by default`() = runBlocking {
        val auth = FakeAuth()
        val cleaner = FakeCleaner()
        val coordinator = AccountDeletionCoordinator(auth, FakeApi(ApiResult.Success(Unit)), cleaner)

        val result = coordinator.delete(deleteLocalData = false)

        assertEquals(DeleteAccountResult.Deleted, result)
        assertEquals(1, auth.signedOut)
        assertEquals(0, cleaner.cleared)
    }

    @Test
    fun `delete account wipes Room only when the user checked the box`() = runBlocking {
        val auth = FakeAuth()
        val cleaner = FakeCleaner()
        val coordinator = AccountDeletionCoordinator(auth, FakeApi(ApiResult.Success(Unit)), cleaner)

        val result = coordinator.delete(deleteLocalData = true)

        assertEquals(DeleteAccountResult.Deleted, result)
        assertEquals(1, auth.signedOut)
        assertEquals(1, cleaner.cleared)
    }

    @Test
    fun `other backend errors do not sign out`() = runBlocking {
        val auth = FakeAuth()
        val cleaner = FakeCleaner()
        val coordinator = AccountDeletionCoordinator(
            auth,
            FakeApi(ApiResult.Failure(500, "ERROR_INTERNO", "Fallo temporal")),
            cleaner
        )

        val result = coordinator.delete(deleteLocalData = false)

        assertTrue(result is DeleteAccountResult.Failed)
        assertEquals(0, auth.signedOut)
        assertEquals(0, cleaner.cleared)
    }

    @Test
    fun `retry after reauth reuses the same local-delete choice`() = runBlocking {
        val auth = FakeAuth()
        val cleaner = FakeCleaner()
        val api = FakeApi(ApiResult.Failure(401, "REAUTH_REQUIRED", "reauth"))
        val coordinator = AccountDeletionCoordinator(auth, api, cleaner)

        assertEquals(DeleteAccountResult.ReauthRequired, coordinator.delete(deleteLocalData = false))
        api.deleteResult = ApiResult.Success(Unit)
        val retried = coordinator.retryAfterReauth(deleteLocalData = false)

        assertEquals(DeleteAccountResult.Deleted, retried)
        assertEquals(2, api.deleteCalls)
        assertEquals(0, cleaner.cleared)
        assertFalse(cleaner.cleared > 0)
    }
}
