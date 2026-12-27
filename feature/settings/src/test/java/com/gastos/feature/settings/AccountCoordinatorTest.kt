package com.gastos.feature.settings

import java.time.Instant
import com.gastos.domain.account.SubscriptionInfo
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.AccountAuthState
import com.gastos.domain.account.AccountUser
import com.gastos.domain.account.SubscriptionPurchase
import com.gastos.feature.ai.AIService
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountPurchaseProvider
import com.gastos.repository.AccountSubscriptionRepository
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountCoordinatorTest {

    @Test
    fun `a restored signed in session does not rearm a sealed billing`() = runBlocking {
        val reached = CompletableDeferred<Unit>()
        val auth = mockk<AccountAuthRepository>(relaxed = true)
        every { auth.state } returns MutableStateFlow<AccountAuthState>(
            AccountAuthState.SignedIn(AccountUser("uid-1", "user@example.com", null, emptyList()))
        )
        coEvery { auth.currentIdToken(any()) } coAnswers {
            reached.complete(Unit)
            null
        }
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.settings } returns flowOf(AppSettings())
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(AccountSessionState())
        coEvery { subscriptions.signOutLocal() } just Runs
        val purchases = mockk<AccountPurchaseProvider>(relaxed = true)
        every { purchases.aiSubscriptionPurchase } returns MutableStateFlow(null)
        every { purchases.premiumPurchaseToken } returns MutableStateFlow(null)
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)
        coEvery { billing.refreshAndAwaitSubscriptionQuery(any()) } returns
            BillingManager.AiSubscriptionQuery(purchase = null, completed = true)
        val ai = mockk<AIService>(relaxed = true)
        every { ai.setManagedAiEnabled(any()) } just Runs

        val coordinator = AccountCoordinator(
            auth = auth,
            settingsRepository = settings,
            subscriptionRepository = subscriptions,
            purchases = purchases,
            api = mockk<FinAiApiClient>(relaxed = true),
            aiService = ai,
            billingManager = billing
        )
        try {
            coordinator.ensureStarted()
            withTimeout(2_000) { reached.await() }
            verify(exactly = 0) { billing.onAccountSignedIn() }
        } finally {
            val scopeField = AccountCoordinator::class.java.getDeclaredField("scope").apply { isAccessible = true }
            (scopeField.get(coordinator) as CoroutineScope).cancel()
        }
    }

    private fun coordinator(
        subscriptions: AccountSubscriptionRepository,
        billing: BillingManager,
        ai: AIService
    ) = AccountCoordinator(
        auth = mockk<AccountAuthRepository>(relaxed = true),
        settingsRepository = mockk(relaxed = true),
        subscriptionRepository = subscriptions,
        purchases = mockk<AccountPurchaseProvider>(relaxed = true),
        api = mockk<FinAiApiClient>(relaxed = true),
        aiService = ai,
        billingManager = billing
    )

    @Test
    fun `startup refreshes the linked session status`() = runBlocking {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(
            AccountSessionState(sessionToken = "session-1", managedAiEnabled = true)
        )
        coEvery { subscriptions.refreshStatus() } returns ApiResult.Failure(
            httpStatus = 500, code = "ERROR", message = "sin red"
        )
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)

        coordinator(subscriptions, billing, mockk(relaxed = true)).refreshSubscriptionStatus()

        coVerify(exactly = 1) { subscriptions.refreshStatus() }
    }

    @Test
    fun `startup skips the status refresh without a session`() = runBlocking {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(AccountSessionState())
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)

        coordinator(subscriptions, billing, mockk(relaxed = true)).refreshSubscriptionStatus()

        coVerify(exactly = 0) { subscriptions.refreshStatus() }
    }

    @Test
    fun `startup clears orphan managed session when play has no subscription`() = runBlocking {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(
            AccountSessionState(sessionToken = "session-1", managedAiEnabled = false)
        )
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)
        coEvery { billing.refreshAndAwaitSubscriptionQuery(any()) } returns
            BillingManager.AiSubscriptionQuery(purchase = null, completed = true)
        val ai = mockk<AIService>(relaxed = true)
        coEvery { subscriptions.signOutLocal() } just Runs
        every { ai.setManagedAiEnabled(any()) } just Runs

        coordinator(subscriptions, billing, ai).cleanupOrphanManagedSession()

        coVerify(exactly = 1) { subscriptions.signOutLocal() }
        verify(exactly = 1) { ai.setManagedAiEnabled(false) }
    }

    @Test
    fun `startup keeps managed session while play still reports it active`() = runBlocking {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(
            AccountSessionState(sessionToken = "session-1", managedAiEnabled = true)
        )
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(true)
        coEvery { billing.refreshAndAwaitSubscriptionQuery(any()) } returns
            BillingManager.AiSubscriptionQuery(
                purchase = SubscriptionPurchase("token-1", "finai_ai_150", null),
                completed = true
            )
        val ai = mockk<AIService>(relaxed = true)
        coEvery { subscriptions.signOutLocal() } just Runs
        every { ai.setManagedAiEnabled(any()) } just Runs

        coordinator(subscriptions, billing, ai).cleanupOrphanManagedSession()

        coVerify(exactly = 0) { subscriptions.signOutLocal() }
        verify(exactly = 0) { ai.setManagedAiEnabled(any()) }
    }

    @Test
    fun `startup keeps the session when play cannot be queried`() = runBlocking {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(
            AccountSessionState(sessionToken = "session-1", managedAiEnabled = true)
        )
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)
        coEvery { billing.refreshAndAwaitSubscriptionQuery(any()) } returns
            BillingManager.AiSubscriptionQuery(purchase = null, completed = false)
        val ai = mockk<AIService>(relaxed = true)
        coEvery { subscriptions.signOutLocal() } just Runs
        every { ai.setManagedAiEnabled(any()) } just Runs

        coordinator(subscriptions, billing, ai).cleanupOrphanManagedSession()

        coVerify(exactly = 0) { subscriptions.signOutLocal() }
        verify(exactly = 0) { ai.setManagedAiEnabled(any()) }
    }

    @Test
    fun `startup does not delete a token saved while play was queried`() = runBlocking {
        val session = MutableStateFlow(
            AccountSessionState(sessionToken = "old-session", managedAiEnabled = false)
        )
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns session
        coEvery { subscriptions.signOutLocal() } just Runs
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)
        coEvery { billing.refreshAndAwaitSubscriptionQuery(any()) } answers {
            // Simula linkWithBackoff guardando la sesión nueva antes del borrado.
            session.value = session.value.copy(sessionToken = "new-session")
            BillingManager.AiSubscriptionQuery(purchase = null, completed = true)
        }
        val ai = mockk<AIService>(relaxed = true)
        every { ai.setManagedAiEnabled(any()) } just Runs

        coordinator(subscriptions, billing, ai).cleanupOrphanManagedSession()

        coVerify(exactly = 0) { subscriptions.signOutLocal() }
        verify(exactly = 0) { ai.setManagedAiEnabled(any()) }
    }

    @Test
    fun `final link failure disables managed AI and persists the warning`() = runBlocking {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(AccountSessionState())
        coEvery { subscriptions.verifyAiSubscription(any()) } returns
            ApiResult.Failure(500, "ERROR", "No se pudo verificar")
        coEvery { subscriptions.disableManaged(any(), any()) } just Runs
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)
        val ai = mockk<AIService>(relaxed = true)
        every { ai.setManagedAiEnabled(any()) } just Runs

        coordinator(subscriptions, billing, ai).linkWithBackoff(
            purchase = SubscriptionPurchase("token-1", "finai_ai_150", null),
            delays = longArrayOf(0L)
        )

        coVerify(exactly = 1) { subscriptions.verifyAiSubscription(any()) }
        coVerify(exactly = 1) { subscriptions.disableManaged(any(), true) }
        verify(exactly = 1) { ai.setManagedAiEnabled(false) }
    }
    @Test
    fun `startup keeps the session while an AI purchase is pending`() = runBlocking {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(
            AccountSessionState(sessionToken = "session-1", managedAiEnabled = true)
        )
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)
        coEvery { billing.refreshAndAwaitSubscriptionQuery(any()) } returns
            BillingManager.AiSubscriptionQuery(
                purchase = null,
                completed = true,
                pending = true
            )
        val ai = mockk<AIService>(relaxed = true)
        coEvery { subscriptions.signOutLocal() } just Runs
        every { ai.setManagedAiEnabled(any()) } just Runs

        coordinator(subscriptions, billing, ai).cleanupOrphanManagedSession()

        coVerify(exactly = 0) { subscriptions.signOutLocal() }
        verify(exactly = 0) { ai.setManagedAiEnabled(any()) }
    }

    @Test
    fun `startup keeps a previously active session when Play returns an empty list`() = runBlocking {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(
            AccountSessionState(sessionToken = "session-1", managedAiEnabled = true)
        )
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)
        coEvery { billing.refreshAndAwaitSubscriptionQuery(any()) } returns
            BillingManager.AiSubscriptionQuery(purchase = null, completed = true)
        val ai = mockk<AIService>(relaxed = true)
        coEvery { subscriptions.signOutLocal() } just Runs
        every { ai.setManagedAiEnabled(any()) } just Runs

        coordinator(subscriptions, billing, ai).cleanupOrphanManagedSession()

        coVerify(exactly = 0) { subscriptions.signOutLocal() }
        verify(exactly = 0) { ai.setManagedAiEnabled(any()) }
    }

    @Test
    fun `startup keeps an active subscription with exhausted quota when Play is empty`() = runBlocking {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(
            AccountSessionState(
                sessionToken = "session-1",
                managedAiEnabled = false,
                subscription = com.gastos.domain.account.SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "ACTIVA"
                )
            )
        )
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)
        coEvery { billing.refreshAndAwaitSubscriptionQuery(any()) } returns
            BillingManager.AiSubscriptionQuery(purchase = null, completed = true)
        val ai = mockk<AIService>(relaxed = true)
        coEvery { subscriptions.signOutLocal() } just Runs
        every { ai.setManagedAiEnabled(any()) } just Runs

        coordinator(subscriptions, billing, ai).cleanupOrphanManagedSession()

        coVerify(exactly = 0) { subscriptions.signOutLocal() }
        verify(exactly = 0) { ai.setManagedAiEnabled(any()) }
    }

    @Test
    fun `resume refreshes a status older than a day`() = runBlocking {
        val now = System.currentTimeMillis()
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(
            AccountSessionState(
                sessionToken = "session-1",
                managedAiEnabled = true,
                lastStatusAtMs = now - 25L * 60L * 60L * 1000L
            )
        )
        coEvery { subscriptions.refreshStatus() } returns ApiResult.Failure(
            httpStatus = 503, code = "ERROR_INTERNO", message = "sin red"
        )
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)

        coordinator(subscriptions, billing, mockk(relaxed = true)).onAppResumed()

        coVerify(timeout = 2_000) { subscriptions.refreshStatus() }
    }

    @Test
    fun `resume skips a status checked less than a day ago`() = runBlocking {
        val now = System.currentTimeMillis()
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(
            AccountSessionState(
                sessionToken = "session-1",
                managedAiEnabled = true,
                lastStatusAtMs = now - 60L * 60L * 1000L
            )
        )
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)

        coordinator(subscriptions, billing, mockk(relaxed = true)).onAppResumed()
        delay(300)

        coVerify(exactly = 0) { subscriptions.refreshStatus() }
    }

    @Test
    fun `a renewed Play plan with an unchanged purchase token bypasses the daily cache once`(): Unit = runBlocking {
        val now: Long = System.currentTimeMillis()
        val subscription = SubscriptionInfo("finai_ai_150", "mensual", "ACTIVA", finPeriodoPlay = Instant.ofEpochMilli(now).toString())
        val initial = AccountSessionState(sessionToken = "session", subscription = subscription, lastStatusAtMs = now)
        val state = MutableStateFlow(initial)
        val subscriptions: AccountSubscriptionRepository = mockk(relaxed = true)
        every { subscriptions.sessionState } returns state
        coEvery { subscriptions.refreshStatus() } returns ApiResult.Failure(503, "ERROR_INTERNO", "offline")
        val subject: AccountCoordinator = coordinator(subscriptions, mockk(relaxed = true), mockk(relaxed = true))
        repeat(3) { subject.onAppResumed() }
        coVerify(exactly = 1, timeout = 2_000) { subscriptions.refreshStatus() }
        state.value = initial.copy(subscription = subscription.copy(finPeriodoPlay = Instant.ofEpochMilli(now - 1_000).toString()))
        subject.onAppResumed()
        coVerify(exactly = 2, timeout = 2_000) { subscriptions.refreshStatus() }
    }

    @Test
    fun `resume respects the exact end of a paid period and never recovers an evicted device`() {
        val expiry: Long = Instant.parse("2026-12-27T13:00:00Z").toEpochMilli()
        val plan = SubscriptionInfo("finai_ai_150", "mensual", "ACTIVA", finPeriodoPlay = "2026-12-27T13:00:00Z")
        val session = AccountSessionState(sessionToken = "session", subscription = plan, lastStatusAtMs = expiry - 1000)
        assertFalse(shouldRefreshStatusOnResume(session, expiry - 1))
        assertTrue(shouldRefreshStatusOnResume(session, expiry))
        assertFalse(shouldRefreshStatusOnResume(session.copy(deviceUnlinked = true), expiry))
        assertFalse(shouldRefreshStatusOnResume(session.copy(sessionToken = null), expiry))
    }

    @Test
    fun `resume helper refreshes missing, future and stale timestamps`() {
        val now = System.currentTimeMillis()
        val base = AccountSessionState(sessionToken = "session-1", managedAiEnabled = true)

        assertTrue(shouldRefreshStatusOnResume(base, now))
        assertTrue(
            shouldRefreshStatusOnResume(
                base.copy(lastStatusAtMs = now + 60_000L),
                now
            )
        )
        assertTrue(
            shouldRefreshStatusOnResume(
                base.copy(lastStatusAtMs = now - 25L * 60L * 60L * 1000L),
                now
            )
        )
        assertFalse(
            shouldRefreshStatusOnResume(
                base.copy(lastStatusAtMs = now - 60L * 60L * 1000L),
                now
            )
        )
        assertFalse(shouldRefreshStatusOnResume(AccountSessionState(), now))
    }
}
