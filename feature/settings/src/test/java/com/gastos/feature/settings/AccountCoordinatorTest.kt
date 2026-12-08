package com.gastos.feature.settings

import com.gastos.domain.account.AccountSessionState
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Test

class AccountCoordinatorTest {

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
    fun `startup clears orphan managed session when play has no subscription`() = runBlocking {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(
            AccountSessionState(sessionToken = "session-1", managedAiEnabled = true)
        )
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)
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
        val ai = mockk<AIService>(relaxed = true)
        coEvery { subscriptions.signOutLocal() } just Runs
        every { ai.setManagedAiEnabled(any()) } just Runs

        coordinator(subscriptions, billing, ai).cleanupOrphanManagedSession()

        coVerify(exactly = 0) { subscriptions.signOutLocal() }
        verify(exactly = 0) { ai.setManagedAiEnabled(any()) }
    }

    @Test
    fun `final link failure disables managed AI`() = runBlocking {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(AccountSessionState())
        coEvery { subscriptions.verifyAiSubscription(any()) } returns
            ApiResult.Failure(500, "ERROR", "No se pudo verificar")
        val billing = mockk<BillingManager>(relaxed = true)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)
        val ai = mockk<AIService>(relaxed = true)
        every { ai.setManagedAiEnabled(any()) } just Runs

        coordinator(subscriptions, billing, ai).linkWithBackoff(
            purchase = SubscriptionPurchase("token-1", "finai_ai_150", null),
            delays = longArrayOf(0L)
        )

        coVerify(exactly = 1) { subscriptions.verifyAiSubscription(any()) }
        verify(exactly = 1) { ai.setManagedAiEnabled(false) }
    }
}
