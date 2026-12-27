package com.gastos.data.account

import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import java.time.Instant
import com.gastos.domain.account.SubscriptionInfo
import android.content.Context
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.domain.account.SubscriptionPurchase
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountPurchaseProvider
import com.gastos.repository.AccountSessionStore
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.SubscriptionStatus
import com.gastos.repository.VerifiedSubscription
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountSubscriptionManagerRefreshTest {

    @Test
    fun `an expired Play period is verified once even if the cached JWT is still valid`(): Unit = runBlocking {
        val now: Long = System.currentTimeMillis()
        val ended = SubscriptionInfo("finai_ai_150", "mensual", "ACTIVA", finPeriodoPlay = Instant.ofEpochMilli(now).toString())
        val renewed: SubscriptionInfo = ended.copy(finPeriodoPlay = Instant.ofEpochMilli(now + 300_000).toString())
        val state = MutableStateFlow(AccountSessionState(sessionToken = "old", sessionExpiresAtMillis = now + 600_000, subscription = ended))
        val store: AccountSessionStore = mockk(relaxed = true)
        every { store.state } returns state
        coEvery { store.saveVerifiedSubscription(any(), any(), any(), any(), any(), any()) } coAnswers {
            state.value = state.value.copy(sessionToken = "fresh", subscription = renewed)
        }
        val auth: AccountAuthRepository = mockk()
        coEvery { auth.currentIdToken(false) } returns "user"
        val api: FinAiApiClient = mockk()
        coEvery { api.checkDeviceSlot("user") } returns ApiResult.Success(Unit)
        coEvery { api.verifySubscription("user", any()) } returns ApiResult.Success(
            VerifiedSubscription("fresh", null, renewed, QuotaSnapshot(), false)
        )
        val purchases: AccountPurchaseProvider = mockk()
        every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(SubscriptionPurchase("original", "finai_ai_150", "mensual"))
        val manager = AccountSubscriptionManager(mockk<Context>(relaxed = true), auth, api, store, purchases)
        val tokens: List<String?> = List(3) { async { manager.sessionToken(false) } }.awaitAll()
        assertTrue(tokens.all { it == "fresh" })
        coVerify(exactly = 1) { api.verifySubscription("user", match { it.purchaseToken == "original" }) }
        coVerify(exactly = 1) { api.checkDeviceSlot("user") }
    }

    @Test
    fun `refresh returns the successful status of the renewed token`() = runBlocking {
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(AccountSessionState(sessionToken = "old"))
        coEvery { store.setSubscription(any()) } just Runs
        coEvery { store.setManagedEnabled(any()) } just Runs
        coEvery { store.setNeedsRelink(any()) } just Runs
        coEvery { store.updateQuota(any()) } just Runs
        coEvery { store.setWarning(any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id"
        val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(
            SubscriptionPurchase("purchase", "finai_ai", "mensual")
        )
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.subscriptionStatus("old", false, any()) } returns ApiResult.Failure(
            httpStatus = 401,
            code = "TOKEN_INVALIDO",
            message = "Sesión caducada"
        )
        coEvery { api.verifySubscription(any(), any()) } returns ApiResult.Success(
            VerifiedSubscription(
                sessionToken = "new",
                expiresAt = null,
                subscription = null,
                quota = QuotaSnapshot(),
                aviso80 = false
            )
        )
        coEvery { api.subscriptionStatus("new", false, any()) } returns ApiResult.Success(
            SubscriptionStatus(
                estado = "ACTIVA",
                subscription = null,
                quota = QuotaSnapshot(),
                aviso80 = false,
                manualFallback = true,
                byokFallback = false
            )
        )

        val result = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = purchases
        ).refreshStatus()
        coVerify(exactly = 1) { store.setManagedEnabled(true) }
        assertTrue("Expected successful retry but received $result", result is ApiResult.Success)
    }


    @Test
    fun `an inactive status clears the old subscription and needs relink`() = runBlocking {
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(
            AccountSessionState(sessionToken = "token")
        )
        coEvery { store.setSubscription(any()) } just Runs
        coEvery { store.setManagedEnabled(any()) } just Runs
        coEvery { store.setNeedsRelink(any()) } just Runs
        coEvery { store.updateQuota(any()) } just Runs
        coEvery { store.setWarning(any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id"
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.subscriptionStatus(any(), any(), any()) } returns ApiResult.Success(
            SubscriptionStatus(
                estado = "VENCIDA",
                subscription = null,
                quota = QuotaSnapshot(),
                aviso80 = false,
                manualFallback = true,
                byokFallback = false
            )
        )
        val purchases = mockk<AccountPurchaseProvider>(relaxed = true)

        AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = purchases
        ).refreshStatus()

        coVerify(exactly = 1) { store.setSubscription(null) }
        coVerify(exactly = 1) { store.setNeedsRelink(true) }
        coVerify(exactly = 1) { store.setManagedEnabled(false) }
        coVerify(exactly = 1) { store.markStatusChecked(any()) }
    }

    @Test
    fun `an expired session without local purchase renews with the account identity`() = runBlocking {
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(
            AccountSessionState(
                sessionToken = "old",
                sessionExpiresAtMillis = System.currentTimeMillis() - 1_000L,
                subscription = com.gastos.domain.account.SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "ACTIVA"
                ),
                managedAiEnabled = true,
                lastStatusAtMs = System.currentTimeMillis() - 1_000L
            )
        )
        coEvery { store.saveVerifiedSubscription(any(), any(), any(), any(), any(), any()) } just Runs
        coEvery { store.updateQuota(any()) } just Runs
        coEvery { store.setSubscription(any()) } just Runs
        coEvery { store.setManagedEnabled(any()) } just Runs
        coEvery { store.setNeedsRelink(any()) } just Runs
        coEvery { store.markStatusChecked(any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "firebase-id"
        val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(null)
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.renewSession("firebase-id") } returns ApiResult.Success(
            VerifiedSubscription(
                sessionToken = "new",
                expiresAt = "2026-12-10T12:00:00Z",
                subscription = com.gastos.domain.account.SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "ACTIVA",
                    finPeriodoPlay = "2027-01-08T12:00:00Z"
                ),
                quota = QuotaSnapshot(escaneosRestantes = 150),
                aviso80 = false
            )
        )
        coEvery { api.subscriptionStatus("new", false, any()) } returns ApiResult.Success(
            SubscriptionStatus(
                estado = "ACTIVA",
                subscription = com.gastos.domain.account.SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "ACTIVA",
                    finPeriodoPlay = "2027-01-08T12:00:00Z"
                ),
                quota = QuotaSnapshot(escaneosRestantes = 149),
                aviso80 = false,
                manualFallback = true,
                byokFallback = true
            )
        )

        AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = purchases
        ).refreshStatus()

        coVerify(exactly = 1) { api.renewSession("firebase-id") }
        coVerify(exactly = 1) {
            store.saveVerifiedSubscription(
                sessionToken = "new",
                expiresAt = any(),
                subscription = any(),
                quota = any(),
                productId = any(),
                basePlanId = any()
            )
        }
        coVerify(exactly = 0) { store.setNeedsRelink(true) }
        coVerify(exactly = 1) { store.markStatusChecked(any()) }
    }

    @Test
    fun `a retried token with inactive status also clears subscription and marks relink`() = runBlocking {
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(AccountSessionState(sessionToken = "old"))
        coEvery { store.setSubscription(any()) } just Runs
        coEvery { store.setManagedEnabled(any()) } just Runs
        coEvery { store.setNeedsRelink(any()) } just Runs
        coEvery { store.updateQuota(any()) } just Runs
        coEvery { store.setWarning(any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id"
        val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(
            SubscriptionPurchase("purchase", "finai_ai", "mensual")
        )
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.subscriptionStatus("old", false, any()) } returns ApiResult.Failure(
            httpStatus = 401,
            code = "TOKEN_INVALIDO",
            message = "Sesión caducada"
        )
        coEvery { api.verifySubscription(any(), any()) } returns ApiResult.Success(
            VerifiedSubscription(
                sessionToken = "new",
                expiresAt = null,
                subscription = null,
                quota = QuotaSnapshot(),
                aviso80 = false
            )
        )
        coEvery { api.subscriptionStatus("new", false, any()) } returns ApiResult.Success(
            SubscriptionStatus(
                estado = "VENCIDA",
                subscription = null,
                quota = QuotaSnapshot(),
                aviso80 = false,
                manualFallback = true,
                byokFallback = false
            )
        )

        AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = purchases
        ).refreshStatus()

        coVerify(exactly = 1) { store.setSubscription(null) }
        coVerify(exactly = 1) { store.setNeedsRelink(true) }
        coVerify(exactly = 1) { store.setManagedEnabled(false) }
        coVerify(exactly = 1) { store.setWarning(any()) }
    }

    @Test
    fun `a retried token that still fails also clears subscription and marks relink`() = runBlocking {
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(AccountSessionState(sessionToken = "old"))
        coEvery { store.setSubscription(any()) } just Runs
        coEvery { store.setManagedEnabled(any()) } just Runs
        coEvery { store.setNeedsRelink(any()) } just Runs
        coEvery { store.updateQuota(any()) } just Runs
        coEvery { store.setWarning(any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id"
        val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(
            SubscriptionPurchase("purchase", "finai_ai", "mensual")
        )
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.subscriptionStatus("old", false, any()) } returns ApiResult.Failure(
            httpStatus = 401,
            code = "TOKEN_INVALIDO",
            message = "Sesión caducada"
        )
        coEvery { api.verifySubscription(any(), any()) } returns ApiResult.Success(
            VerifiedSubscription(
                sessionToken = "new",
                expiresAt = null,
                subscription = null,
                quota = QuotaSnapshot(),
                aviso80 = false
            )
        )
        coEvery { api.subscriptionStatus("new", false, any()) } returns ApiResult.Failure(
            httpStatus = 403,
            code = "SIN_SUSCRIPCION",
            message = "Sin suscripción"
        )

        AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = purchases
        ).refreshStatus()

        coVerify(exactly = 1) { store.setSubscription(null) }
        coVerify(exactly = 1) { store.setNeedsRelink(true) }
        coVerify(exactly = 1) { store.setManagedEnabled(false) }
        coVerify(exactly = 1) { store.setWarning(any()) }
    }

    @Test
    fun `a device unlinked 403 keeps the subscription and offers recovery`() = runBlocking {
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(
            AccountSessionState(
                sessionToken = "token",
                subscription = com.gastos.domain.account.SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "ACTIVA"
                ),
                managedAiEnabled = true,
                lastStatusAtMs = System.currentTimeMillis()
            )
        )
        coEvery { store.setSubscription(any()) } just Runs
        coEvery { store.setNeedsRelink(any()) } just Runs
        coEvery { store.setDeviceUnlinked(any()) } just Runs
        coEvery { store.setManagedEnabled(any()) } just Runs
        coEvery { store.markStatusChecked(any()) } just Runs
        coEvery { store.setWarning(any()) } just Runs

        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.subscriptionStatus("token", false, any()) } returns ApiResult.Failure(
            httpStatus = 403,
            code = "DISPOSITIVO_NO_VINCULADO",
            message = "Este dispositivo ya no está entre los 3."
        )

        val result = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = mockk<AccountAuthRepository>(relaxed = true),
            api = api,
            store = store,
            purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        ).refreshStatus()

        assertEquals("DISPOSITIVO_NO_VINCULADO", (result as ApiResult.Failure).code)
        coVerify(exactly = 0) { store.setSubscription(null) }
        coVerify(exactly = 1) { store.setDeviceUnlinked(true) }
        coVerify(exactly = 1) {
            store.setWarning(
                "Este móvil ya no está entre los 3 vinculados a tu IA. " +
                    "Recupéralo para volver a usarla."
            )
        }
    }

    @Test
    fun `a device 403 while refreshing the token does not become inactivity`() = runBlocking {
        val store = mockk<AccountSessionStore>(relaxed = true)
        val state = MutableStateFlow(AccountSessionState(sessionToken = "old"))
        every { store.state } returns state
        coEvery { store.setSubscription(any()) } just Runs
        coEvery { store.setNeedsRelink(any()) } just Runs
        coEvery { store.setDeviceUnlinked(any()) } answers {
            state.value = state.value.copy(deviceUnlinked = args[0] as Boolean)
        }
        coEvery { store.setManagedEnabled(any()) } just Runs
        coEvery { store.markStatusChecked(any()) } just Runs
        coEvery { store.setWarning(any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id"
        val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(
            SubscriptionPurchase("purchase", "finai_ai_150", "mensual")
        )
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.subscriptionStatus("old", false, any()) } returns ApiResult.Failure(
            httpStatus = 401,
            code = "TOKEN_INVALIDO",
            message = "Sesión caducada"
        )
        coEvery { api.verifySubscription(any(), any()) } returns ApiResult.Failure(
            httpStatus = 403,
            code = "DISPOSITIVO_NO_VINCULADO",
            message = "Este dispositivo ya no está entre los 3."
        )

        AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = purchases
        ).refreshStatus()

        coVerify(exactly = 0) { store.setSubscription(null) }
        coVerify(exactly = 1) { store.setDeviceUnlinked(true) }
    }

    @Test
    fun `recovering the device slot renews the session instead of retrying status`() = runBlocking {
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(
            AccountSessionState(
                sessionToken = "old",
                subscription = com.gastos.domain.account.SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "ACTIVA"
                )
            )
        )
        coEvery { store.saveVerifiedSubscription(any(), any(), any(), any(), any(), any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(true) } returns "firebase-id"
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.renewSession("firebase-id", recover = true) } returns ApiResult.Success(
            VerifiedSubscription(
                sessionToken = "new",
                expiresAt = null,
                subscription = null,
                quota = QuotaSnapshot(),
                aviso80 = false
            )
        )

        val manager = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        )

        assertTrue(manager.recoverDeviceSlot() is ApiResult.Success)
        coVerify(exactly = 1) { api.renewSession("firebase-id", recover = true) }
        coVerify(exactly = 1) {
            store.saveVerifiedSubscription(
                sessionToken = "new",
                expiresAt = null,
                subscription = null,
                quota = any(),
                productId = any(),
                basePlanId = any()
            )
        }
    }

    @Test
    fun `a transient link failure does not persist needsRelink or warning`() = runBlocking {
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(AccountSessionState())

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(false) } returns "id"
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.verifySubscription(any(), any()) } returns ApiResult.Failure(
            httpStatus = 503,
            code = "ERROR_INTERNO",
            message = "Google Play no respondió"
        )

        val manager = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        )

        manager.verifyAiSubscription(
            SubscriptionPurchase("purchase", "finai_ai_150", "mensual")
        )

        assertEquals("Google Play no respondió", manager.linkState.value.error)
        coVerify(exactly = 0) { store.setNeedsRelink(any()) }
        coVerify(exactly = 0) { store.setWarning(any()) }
    }

    @Test
    fun `a device failure while linking marks recovery without a retry notice`() = runBlocking {
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(AccountSessionState())
        coEvery { store.setDeviceUnlinked(any()) } just Runs
        coEvery { store.setNeedsRelink(any()) } just Runs
        coEvery { store.setManagedEnabled(any()) } just Runs
        coEvery { store.markStatusChecked(any()) } just Runs
        coEvery { store.setWarning(any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(false) } returns "id"
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.verifySubscription(any(), any()) } returns ApiResult.Failure(
            httpStatus = 403,
            code = "DISPOSITIVO_NO_VINCULADO",
            message = "Este dispositivo ya no está entre los 3."
        )

        val manager = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        )

        manager.verifyAiSubscription(
            SubscriptionPurchase("purchase", "finai_ai_150", "mensual")
        )

        coVerify(exactly = 0) { store.setSubscription(null) }
        coVerify(exactly = 1) { store.setDeviceUnlinked(true) }
        assertNull(manager.linkState.value.error)
    }

    @Test
    fun `a definitive 403 from status clears the session immediately`() = runBlocking {
        val now = System.currentTimeMillis()
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(
            AccountSessionState(
                sessionToken = "token",
                subscription = com.gastos.domain.account.SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "ACTIVA"
                ),
                managedAiEnabled = true,
                lastStatusAtMs = now
            )
        )
        coEvery { store.setSubscription(any()) } just Runs
        coEvery { store.setManagedEnabled(any()) } just Runs
        coEvery { store.setNeedsRelink(any()) } just Runs
        coEvery { store.markStatusChecked(any()) } just Runs
        coEvery { store.setWarning(any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id"
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.subscriptionStatus("token", false, any()) } returns ApiResult.Failure(
            httpStatus = 403,
            code = "SIN_SUSCRIPCION",
            message = "La suscripción no está activa"
        )

        val result = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        ).refreshStatus()

        assertEquals("SIN_SUSCRIPCION", (result as ApiResult.Failure).code)
        coVerify(exactly = 1) { store.setSubscription(null) }
        coVerify(exactly = 1) { store.setNeedsRelink(true) }
        coVerify(exactly = 1) { store.setManagedEnabled(false) }
        coVerify(exactly = 1) { store.markStatusChecked(any()) }
    }

    @Test
    fun `a definitive 403 from renew clears the session immediately`() = runBlocking {
        val now = System.currentTimeMillis()
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(
            AccountSessionState(
                sessionToken = "old",
                sessionExpiresAtMillis = now - 1_000L,
                subscription = com.gastos.domain.account.SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "ACTIVA"
                ),
                managedAiEnabled = true,
                lastStatusAtMs = now
            )
        )
        coEvery { store.setSubscription(any()) } just Runs
        coEvery { store.setManagedEnabled(any()) } just Runs
        coEvery { store.setNeedsRelink(any()) } just Runs
        coEvery { store.markStatusChecked(any()) } just Runs
        coEvery { store.setWarning(any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "firebase-id"
        val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(null)
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.renewSession("firebase-id") } returns ApiResult.Failure(
            httpStatus = 403,
            code = "SIN_SUSCRIPCION",
            message = "No hay una suscripción activa vinculada"
        )

        val token = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = purchases
        ).sessionToken(forceRefresh = true)

        assertNull(token)
        coVerify(exactly = 1) { store.setSubscription(null) }
        coVerify(exactly = 1) { store.setNeedsRelink(true) }
        coVerify(exactly = 1) { store.setManagedEnabled(false) }
        coVerify(exactly = 1) { store.markStatusChecked(any()) }
    }

    @Test
    fun `a failed link persists the warning and needs relink`() = runBlocking {
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(AccountSessionState(sessionToken = "token"))
        coEvery { store.setWarning(any()) } just Runs
        coEvery { store.setNeedsRelink(any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id"
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.verifySubscription(any(), any()) } returns ApiResult.Failure(
            httpStatus = 403,
            code = "SIN_SUSCRIPCION",
            message = "No hay una suscripción activa vinculada"
        )

        val result = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        ).verifyAiSubscription(
            SubscriptionPurchase(
                purchaseToken = "purchase-token",
                productId = "finai_ai_150",
                basePlanId = "mensual"
            )
        )

        assertEquals("SIN_SUSCRIPCION", (result as ApiResult.Failure).code)
        coVerify(exactly = 1) { store.setNeedsRelink(true) }
        coVerify(exactly = 1) { store.setWarning("No hay una suscripción activa vinculada") }
    }

    @Test
    fun `a server error does not clear the session`() = runBlocking {
        val now = System.currentTimeMillis()
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(
            AccountSessionState(
                sessionToken = "token",
                subscription = com.gastos.domain.account.SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "ACTIVA"
                ),
                managedAiEnabled = true,
                lastStatusAtMs = now
            )
        )
        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id"
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.subscriptionStatus("token", false, any()) } returns ApiResult.Failure(
            httpStatus = 503,
            code = "ERROR_INTERNO",
            message = "Servicio no disponible"
        )

        AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        ).refreshStatus()

        coVerify(exactly = 0) { store.setSubscription(null) }
        coVerify(exactly = 0) { store.setNeedsRelink(true) }
        coVerify(exactly = 0) { store.setManagedEnabled(false) }
    }

    @Test
    fun `an unlinked device with a local purchase does not re-add itself`() = runBlocking {
        val state = MutableStateFlow(
            AccountSessionState(
                sessionToken = "old",
                sessionExpiresAtMillis = System.currentTimeMillis() - 1_000L,
                subscription = com.gastos.domain.account.SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "ACTIVA"
                ),
                managedAiEnabled = false,
                deviceUnlinked = true,
                lastStatusAtMs = System.currentTimeMillis()
            )
        )
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns state

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id"
        val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(
            SubscriptionPurchase("purchase", "finai_ai_150", "mensual")
        )
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.verifySubscription(any(), any()) } returns ApiResult.Success(
            VerifiedSubscription(
                sessionToken = "new",
                expiresAt = null,
                subscription = null,
                quota = QuotaSnapshot(),
                aviso80 = false
            )
        )

        val token = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = purchases
        ).sessionToken(forceRefresh = true)

        assertNull(token)
        coVerify(exactly = 0) { api.verifySubscription(any(), any()) }
        coVerify(exactly = 0) { api.renewSession(any()) }
        assertTrue(state.value.deviceUnlinked)
    }

    @Test
    fun `an expired token with local purchase checks the slot and does not verify an evicted device`() =
        runBlocking {
            val state = MutableStateFlow(
                AccountSessionState(
                    sessionToken = "expired",
                    sessionExpiresAtMillis = System.currentTimeMillis() - 1_000L,
                    subscription = com.gastos.domain.account.SubscriptionInfo(
                        productId = "finai_ai_150",
                        basePlanId = "mensual",
                        estado = "ACTIVA"
                    ),
                    managedAiEnabled = true
                )
            )
            val store = mockk<AccountSessionStore>(relaxed = true)
            every { store.state } returns state
            coEvery { store.setDeviceUnlinked(any()) } just Runs

            val auth = mockk<AccountAuthRepository>(relaxed = true)
            coEvery { auth.currentIdToken(any()) } returns "id"
            val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
            every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(
                SubscriptionPurchase("purchase", "finai_ai_150", "mensual")
            )
            val api = mockk<FinAiApiClient>(relaxed = true)
            coEvery { api.checkDeviceSlot("id") } returns ApiResult.Failure(
                httpStatus = 403,
                code = "DISPOSITIVO_NO_VINCULADO",
                message = "Este móvil ya no está entre los 3."
            )
            // Si el guard fallara, /verify respondería 200 y reañadiría el móvil.
            coEvery { api.verifySubscription(any(), any()) } returns ApiResult.Success(
                VerifiedSubscription(
                    sessionToken = "new",
                    expiresAt = null,
                    subscription = null,
                    quota = QuotaSnapshot(),
                    aviso80 = false
                )
            )

            val token = AccountSubscriptionManager(
                context = mockk<Context>(relaxed = true),
                auth = auth,
                api = api,
                store = store,
                purchases = purchases
            ).sessionToken(forceRefresh = false)

            assertNull(token)
            coVerify(exactly = 1) { api.checkDeviceSlot("id") }
            coVerify(exactly = 0) { api.verifySubscription(any(), any()) }
            coVerify(exactly = 0) { api.renewSession(any(), any()) }
            coVerify(exactly = 1) { store.setDeviceUnlinked(true) }
            coVerify(exactly = 1) { store.setNeedsRelink(true) }
        }

    @Test
    fun `an expired token without local purchase checks the slot and does not renew an evicted device`() =
        runBlocking {
            val state = MutableStateFlow(
                AccountSessionState(
                    sessionToken = "expired",
                    sessionExpiresAtMillis = System.currentTimeMillis() - 1_000L,
                    managedAiEnabled = true
                )
            )
            val store = mockk<AccountSessionStore>(relaxed = true)
            every { store.state } returns state
            coEvery { store.setDeviceUnlinked(any()) } just Runs

            val auth = mockk<AccountAuthRepository>(relaxed = true)
            coEvery { auth.currentIdToken(any()) } returns "id"
            val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
            every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(null)
            val api = mockk<FinAiApiClient>(relaxed = true)
            coEvery { api.checkDeviceSlot("id") } returns ApiResult.Failure(
                httpStatus = 403,
                code = "DISPOSITIVO_NO_VINCULADO",
                message = "Este móvil ya no está entre los 3."
            )
            coEvery { api.renewSession(any(), any()) } returns ApiResult.Success(
                VerifiedSubscription(
                    sessionToken = "new",
                    expiresAt = null,
                    subscription = null,
                    quota = QuotaSnapshot(),
                    aviso80 = false
                )
            )

            val token = AccountSubscriptionManager(
                context = mockk<Context>(relaxed = true),
                auth = auth,
                api = api,
                store = store,
                purchases = purchases
            ).sessionToken(forceRefresh = false)

            assertNull(token)
            coVerify(exactly = 1) { api.checkDeviceSlot("id") }
            coVerify(exactly = 0) { api.renewSession(any(), any()) }
            coVerify(exactly = 0) { api.verifySubscription(any(), any()) }
            coVerify(exactly = 1) { store.setDeviceUnlinked(true) }
        }

    @Test
    fun `a transient slot check failure does not block the normal renewal`() = runBlocking {
        val state = MutableStateFlow(
            AccountSessionState(
                sessionToken = "expired",
                sessionExpiresAtMillis = System.currentTimeMillis() - 1_000L,
                subscription = com.gastos.domain.account.SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "ACTIVA"
                ),
                managedAiEnabled = true
            )
        )
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns state
        coEvery { store.saveVerifiedSubscription(any(), any(), any(), any(), any(), any()) } just Runs

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id"
        val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(
            SubscriptionPurchase("purchase", "finai_ai_150", "mensual")
        )
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot("id") } returns ApiResult.Failure(
            httpStatus = 0,
            code = "NETWORK",
            message = "Sin conexión"
        )
        coEvery { api.verifySubscription(any(), any()) } returns ApiResult.Success(
            VerifiedSubscription(
                sessionToken = "new",
                expiresAt = null,
                subscription = null,
                quota = QuotaSnapshot(),
                aviso80 = false
            )
        )

        val token = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = purchases
        ).sessionToken(forceRefresh = false)

        assertEquals("new", token)
        coVerify(exactly = 1) { api.verifySubscription(any(), any()) }
        coVerify(exactly = 0) { store.setDeviceUnlinked(true) }
    }

    @Test
    fun `refresh status without a session reports the unlinked device instead of a stale token`() =
        runBlocking {
            val state = MutableStateFlow(
                AccountSessionState(
                    sessionToken = null,
                    deviceUnlinked = true,
                    managedAiEnabled = false
                )
            )
            val store = mockk<AccountSessionStore>(relaxed = true)
            every { store.state } returns state
            val api = mockk<FinAiApiClient>(relaxed = true)

            val result = AccountSubscriptionManager(
                context = mockk<Context>(relaxed = true),
                auth = mockk<AccountAuthRepository>(relaxed = true),
                api = api,
                store = store,
                purchases = mockk<AccountPurchaseProvider>(relaxed = true)
            ).refreshStatus()

            assertTrue(result is ApiResult.Failure)
            result as ApiResult.Failure
            assertEquals(403, result.httpStatus)
            assertEquals("DISPOSITIVO_NO_VINCULADO", result.code)
            coVerify(exactly = 0) { api.subscriptionStatus(any(), any(), any()) }
        }

    @Test
    fun `an unlinked device without local purchase does not renew silently`() = runBlocking {
        val state = MutableStateFlow(
            AccountSessionState(
                sessionToken = "expired",
                sessionExpiresAtMillis = System.currentTimeMillis() - 1_000L,
                deviceUnlinked = true,
                managedAiEnabled = false
            )
        )
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns state

        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id"
        val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(null)
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.checkDeviceSlot(any()) } returns ApiResult.Success(Unit)
        coEvery { api.renewSession(any()) } returns ApiResult.Success(
            VerifiedSubscription(
                sessionToken = "new",
                expiresAt = null,
                subscription = null,
                quota = QuotaSnapshot(),
                aviso80 = false
            )
        )

        val token = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = purchases
        ).sessionToken(forceRefresh = false)

        assertNull(token)
        coVerify(exactly = 0) { api.renewSession(any()) }
        assertTrue(state.value.deviceUnlinked)
    }
}
