package com.gastos.data.account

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
import org.junit.Test

class AccountSubscriptionManagerRefreshTest {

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
    fun `a device limit failure keeps a specific message instead of asking to relink`() = runBlocking {
        val now = System.currentTimeMillis()
        val store = mockk<AccountSessionStore>(relaxed = true)
        every { store.state } returns MutableStateFlow(
            AccountSessionState(
                sessionToken = "expired",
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
        coEvery { api.renewSession("firebase-id") } returns ApiResult.Failure(
            httpStatus = 403,
            code = "LIMITE_DISPOSITIVOS",
            message = "Esta suscripción ya está activa en 3 dispositivos."
        )

        val result = AccountSubscriptionManager(
            context = mockk<Context>(relaxed = true),
            auth = auth,
            api = api,
            store = store,
            purchases = purchases
        ).refreshStatus()

        val failure = result as ApiResult.Failure
        assertEquals("LIMITE_DISPOSITIVOS", failure.code)
        assertEquals(DEVICE_LIMIT_MESSAGE, failure.message)
        coVerify(exactly = 1) { store.setWarning(DEVICE_LIMIT_MESSAGE) }
        coVerify(exactly = 1) { store.setNeedsRelink(true) }
        coVerify(exactly = 1) { store.setManagedEnabled(false) }
        // No se degrada a inactividad genérica: la suscripción existe, solo está el límite.
        coVerify(exactly = 0) { store.setSubscription(null) }
    }
}
