package com.gastos.feature.settings

import com.gastos.domain.account.AccountAuthResult
import com.gastos.domain.account.AccountAuthState
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.AccountUser
import com.gastos.domain.account.SubscriptionLinkState
import com.gastos.feature.ai.AIService
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountSubscriptionRepository
import com.gastos.repository.FinAiApiClient
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val user = AccountUser("uid-1", "user@example.com", null, emptyList())

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun cleanup() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        auth: AccountAuthRepository,
        billing: BillingManager
    ): AccountViewModel {
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        every { subscriptions.sessionState } returns MutableStateFlow(AccountSessionState())
        every { subscriptions.linkState } returns MutableStateFlow(SubscriptionLinkState())
        every { billing.isPremium } returns MutableStateFlow(false)
        every { billing.isAiSubscriptionActive } returns MutableStateFlow(false)
        val coordinator = mockk<AccountCoordinator>(relaxed = true)
        every { coordinator.ensureStarted() } just Runs
        return AccountViewModel(
            auth = auth,
            subscriptionRepository = subscriptions,
            deletion = mockk(relaxed = true),
            api = mockk<FinAiApiClient>(relaxed = true),
            settingsRepository = mockk(relaxed = true),
            billingManager = billing,
            coordinator = coordinator,
            aiService = mockk<AIService>(relaxed = true)
        )
    }

    @Test
    fun `an explicit login rearms a sealed billing`() = runTest(dispatcher) {
        val auth = mockk<AccountAuthRepository>(relaxed = true)
        every { auth.state } returns MutableStateFlow<AccountAuthState>(AccountAuthState.SignedOut)
        coEvery { auth.signInWithEmail(any(), any()) } returns AccountAuthResult.Success(user)
        val billing = mockk<BillingManager>(relaxed = true)
        val model = viewModel(auth, billing)

        model.signInWithEmail("user@example.com", "secret")
        advanceUntilIdle()

        verify(exactly = 1) { billing.onAccountSignedIn() }
    }
}
