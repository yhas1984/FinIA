package com.gastos.feature.settings

import com.gastos.domain.account.AccountAuthResult
import com.gastos.domain.account.AccountAuthState
import com.gastos.domain.account.AccountProfileType
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.AccountUser
import com.gastos.domain.account.SubscriptionLinkState
import com.gastos.domain.account.SubscriptionPurchase
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountProfile
import com.gastos.repository.AiChatRequest
import com.gastos.repository.AiFile
import com.gastos.repository.AiProxyResponse
import com.gastos.repository.AccountSubscriptionRepository
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.GoogleSessionSignOut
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
        override suspend fun renewSession(idToken: String, recover: Boolean): ApiResult<VerifiedSubscription> = error("not used")
        override suspend fun checkDeviceSlot(idToken: String): ApiResult<Unit> = error("not used")
        override suspend fun subscriptionStatus(sessionToken: String, refresh: Boolean, purchaseToken: String?): ApiResult<SubscriptionStatus> = error("not used")
        override suspend fun chat(sessionToken: String, request: AiChatRequest): ApiResult<AiProxyResponse> = error("not used")
        override suspend fun ocr(sessionToken: String, file: AiFile, metadataJson: String, idempotencyKey: String?): ApiResult<AiProxyResponse> = error("not used")
    }

    private class FakeSubscriptions : AccountSubscriptionRepository {
        override val sessionState = MutableStateFlow(AccountSessionState(sessionToken = "session"))
        override val linkState = MutableStateFlow(SubscriptionLinkState())
        var signedOut = 0
        override suspend fun clearLinkError() = Unit
        override suspend fun verifyAiSubscription(purchase: SubscriptionPurchase): ApiResult<VerifiedSubscription> = error("not used")
        override suspend fun retryLink(): ApiResult<VerifiedSubscription> = error("not used")
        override suspend fun linkLegacyPremium(purchaseToken: String): ApiResult<Unit> = error("not used")
        override suspend fun refreshStatus(): ApiResult<SubscriptionStatus> = error("not used")
        override suspend fun recoverDeviceSlot(): ApiResult<VerifiedSubscription> = error("not used")
        override suspend fun disableManaged(reason: String, needsRelink: Boolean) { error("not used") }
        override suspend fun signOutLocal() { signedOut++ }
    }

    private class FakeCleaner(var fail: Boolean = false) : LocalDataCleaner {
        var cleared = 0
        override suspend fun clearLocalData() {
            if (fail) error("Room bloqueada")
            cleared++
        }
    }

    private class FakeGoogleSignOut : GoogleSessionSignOut {
        var signedOut = 0
        override fun signOut() { signedOut++ }
    }

    private class FakeLocalStateCleaner(
        var walletOk: Boolean = true,
        var billingOk: Boolean = true
    ) : AccountLocalStateCleaner {
        var walletCleared = 0
        var billingCleared = 0
        override suspend fun clearWalletCapture(): Boolean {
            walletCleared++
            return walletOk
        }
        override suspend fun clearBillingState(): Boolean {
            billingCleared++
            return billingOk
        }
    }

    @Test
    fun `failed sign out reports partial cleanup and remaining cleaners still run`() = runBlocking {
        val auth = FakeAuth()
        val cleaner = FakeCleaner()
        val state = FakeLocalStateCleaner()
        val google = object : GoogleSessionSignOut {
            override fun signOut() = error("Google session unavailable")
        }
        val coordinator = AccountDeletionCoordinator(
            auth, FakeApi(ApiResult.Success(Unit)), FakeSubscriptions(), cleaner, google, state
        )

        assertEquals(DeleteAccountResult.Deleted(localCleanupFailed = true), coordinator.delete(true))
        assertEquals(1, auth.signedOut)
        assertEquals(1, cleaner.cleared)
        assertEquals(1, state.walletCleared)
        assertEquals(2, state.billingCleared)
    }

    @Test
    fun `reauth required keeps account and local data untouched`() = runBlocking {
        val auth = FakeAuth()
        val cleaner = FakeCleaner()
        val api = FakeApi(ApiResult.Failure(401, "REAUTH_REQUIRED", "Vuelve a iniciar sesión"))
        val coordinator = AccountDeletionCoordinator(auth, api, FakeSubscriptions(), cleaner, FakeGoogleSignOut(), FakeLocalStateCleaner())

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
        val coordinator = AccountDeletionCoordinator(
            auth, FakeApi(ApiResult.Success(Unit)), FakeSubscriptions(), cleaner, FakeGoogleSignOut(),
            FakeLocalStateCleaner()
        )

        val result = coordinator.delete(deleteLocalData = false)

        assertEquals(DeleteAccountResult.Deleted(), result)
        assertEquals(1, auth.signedOut)
        assertEquals(0, cleaner.cleared)
    }

    @Test
    fun `delete account wipes Room only when the user checked the box`() = runBlocking {
        val auth = FakeAuth()
        val cleaner = FakeCleaner()

        val subscriptions = FakeSubscriptions()
        val coordinator = AccountDeletionCoordinator(
            auth, FakeApi(ApiResult.Success(Unit)), subscriptions, cleaner, FakeGoogleSignOut(),
            FakeLocalStateCleaner()
        )

        val result = coordinator.delete(deleteLocalData = true)

        assertEquals(DeleteAccountResult.Deleted(), result)
        assertEquals(1, auth.signedOut)
        assertEquals(1, subscriptions.signedOut)
        assertEquals(1, cleaner.cleared)
    }

    @Test
    fun `local cleanup failure is reported without undoing account deletion`() = runBlocking {
        val auth = FakeAuth()
        val coordinator = AccountDeletionCoordinator(
            auth,
            FakeApi(ApiResult.Success(Unit)),
            FakeSubscriptions(),
            FakeCleaner(fail = true),
            FakeGoogleSignOut(),
            FakeLocalStateCleaner()
        )

        val result = coordinator.delete(deleteLocalData = true)

        assertEquals(DeleteAccountResult.Deleted(localCleanupFailed = true), result)
        assertEquals(1, auth.signedOut)
    }

    @Test
    fun `other backend errors do not sign out`() = runBlocking {
        val auth = FakeAuth()
        val cleaner = FakeCleaner()
        val coordinator = AccountDeletionCoordinator(
            auth,
            FakeApi(ApiResult.Failure(500, "ERROR_INTERNO", "Fallo temporal")),
            FakeSubscriptions(),
            cleaner,
            FakeGoogleSignOut(),
            FakeLocalStateCleaner()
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
        val coordinator = AccountDeletionCoordinator(auth, api, FakeSubscriptions(), cleaner, FakeGoogleSignOut(), FakeLocalStateCleaner())

        assertEquals(DeleteAccountResult.ReauthRequired, coordinator.delete(deleteLocalData = false))
        api.deleteResult = ApiResult.Success(Unit)
        val retried = coordinator.retryAfterReauth(deleteLocalData = false)

        assertEquals(DeleteAccountResult.Deleted(), retried)
        assertEquals(2, api.deleteCalls)
        assertEquals(0, cleaner.cleared)
        assertFalse(cleaner.cleared > 0)
    }
    @Test
    fun `deleting the account closes the Google Sheets session too`() = runBlocking {
        val google = FakeGoogleSignOut()
        val coordinator = AccountDeletionCoordinator(
            FakeAuth(),
            FakeApi(ApiResult.Success(Unit)),
            FakeSubscriptions(),
            FakeCleaner(),
            google,
            FakeLocalStateCleaner()
        )

        coordinator.delete(deleteLocalData = false)

        assertEquals(1, google.signedOut)
    }

    @Test
    fun `local delete clears wallet always and billing only with the checkbox`() = runBlocking {
        val local = FakeLocalStateCleaner()
        val coordinator = AccountDeletionCoordinator(
            FakeAuth(),
            FakeApi(ApiResult.Success(Unit)),
            FakeSubscriptions(),
            FakeCleaner(),
            FakeGoogleSignOut(),
            local
        )

        coordinator.delete(deleteLocalData = false)
        assertEquals(1, local.walletCleared)
        assertEquals(0, local.billingCleared)

        coordinator.delete(deleteLocalData = true)
        assertEquals(2, local.walletCleared)
        // Sello temprano antes del wipe y sello final después.
        assertEquals(2, local.billingCleared)
    }

    @Test
    fun `the final billing seal runs after the local wipe even if the wipe fails`() = runBlocking {
        val order = mutableListOf<String>()
        val coordinator = AccountDeletionCoordinator(
            FakeAuth(),
            FakeApi(ApiResult.Success(Unit)),
            FakeSubscriptions(),
            object : LocalDataCleaner {
                override suspend fun clearLocalData() {
                    order += "local"
                    throw IllegalStateException("Room bloqueada")
                }
            },
            FakeGoogleSignOut(),
            object : AccountLocalStateCleaner {
                override suspend fun clearWalletCapture(): Boolean = true
                override suspend fun clearBillingState(): Boolean {
                    order += "billing"
                    return true
                }
            }
        )

        val result = coordinator.delete(deleteLocalData = true)

        assertEquals(DeleteAccountResult.Deleted(localCleanupFailed = true), result)
        assertEquals(listOf("billing", "local", "billing"), order)
    }

    @Test
    fun `a failed wallet clear marks partial cleanup and keeps the total message away`() = runBlocking {
        val coordinator = AccountDeletionCoordinator(
            FakeAuth(),
            FakeApi(ApiResult.Success(Unit)),
            FakeSubscriptions(),
            FakeCleaner(),
            FakeGoogleSignOut(),
            FakeLocalStateCleaner(walletOk = false)
        )

        val result = coordinator.delete(deleteLocalData = true)

        assertEquals(DeleteAccountResult.Deleted(localCleanupFailed = true), result)
        val message = deletionSuccessMessage(localCleanupFailed = true, deletedLocalData = true)
        assertTrue(message.contains("no se pudieron borrar todos los datos locales"))
        assertFalse(message.contains("datos de este móvil borrados"))
    }

    @Test
    fun `a failed billing clear marks partial cleanup`() = runBlocking {
        val coordinator = AccountDeletionCoordinator(
            FakeAuth(),
            FakeApi(ApiResult.Success(Unit)),
            FakeSubscriptions(),
            FakeCleaner(),
            FakeGoogleSignOut(),
            FakeLocalStateCleaner(billingOk = false)
        )

        assertEquals(
            DeleteAccountResult.Deleted(localCleanupFailed = true),
            coordinator.delete(deleteLocalData = true)
        )
    }

}
