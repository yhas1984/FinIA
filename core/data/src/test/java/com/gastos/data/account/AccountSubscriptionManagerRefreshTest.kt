package com.gastos.data.account

import android.content.Context
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountPurchaseProvider
import com.gastos.repository.AccountSessionStore
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.SubscriptionStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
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
    }
}
