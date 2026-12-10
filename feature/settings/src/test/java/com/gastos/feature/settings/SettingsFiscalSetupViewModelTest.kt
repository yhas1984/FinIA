package com.gastos.feature.settings

import com.gastos.domain.model.FiscalActivityType
import com.gastos.domain.model.FiscalContributorType
import com.gastos.domain.model.FiscalTerritory
import com.gastos.domain.model.IrpfRegime
import com.gastos.domain.model.SpanishFiscalSetup
import com.gastos.domain.model.VatRegime
import com.gastos.repository.ExchangeRateProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsFiscalSetupViewModelTest {

    @Test
    fun `SettingsViewModel saveFiscalSetup saves previousYearNetIncome and confirmedAt`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val saved = mutableListOf<SpanishFiscalSetup>()
            val repo = mockk<SettingsRepository>(relaxed = true) {
                every { settings } returns MutableStateFlow(AppSettings())
                every { floatingButtonPositions } returns MutableStateFlow(emptyMap())
                coEvery { saveFiscalSetup(capture(saved)) } returns Unit
            }
            val billing = mockk<BillingManager>(relaxed = true) {
                every { isDebugBuild } returns false
                every { isPremium } returns MutableStateFlow(false)
                every { hasLifetimePro } returns MutableStateFlow(false)
                every { hasStoredLifetimePro } returns MutableStateFlow(false)
                every { isPurchaseStateKnown } returns MutableStateFlow(true)
                every { productDetails } returns MutableStateFlow(null)
                every { isConnecting } returns MutableStateFlow(false)
                every { isPriceLoading } returns MutableStateFlow(false)
                every { purchaseError } returns MutableStateFlow(null)
                every { hasPendingPurchase } returns MutableStateFlow(false)
                every { hasAiPendingPurchase } returns MutableStateFlow(false)
                every { billingNotice } returns MutableStateFlow(null)
                every { aiPlanOffers } returns MutableStateFlow(emptyList())
                every { isAiSubscriptionActive } returns MutableStateFlow(false)
            }
            val rates = mockk<ExchangeRateProvider>(relaxed = true) {
                every { this@mockk.rates } returns MutableStateFlow(emptyMap())
                every { lastUpdated } returns MutableStateFlow(null)
            }
            val vm = SettingsViewModel(
                settingsRepository = repo,
                aiService = mockk(relaxed = true),
                billingManager = billing,
                exchangeRateProvider = rates,
                dailyReminderScheduler = mockk(relaxed = true)
            )
            val store = androidx.lifecycle.ViewModelStore().apply { put("vm", vm) }
            try {
                advanceUntilIdle()
                val setup = SpanishFiscalSetup(
                    country = "ES",
                    territory = FiscalTerritory.COMUN,
                    indirectTerritory = FiscalTerritory.COMUN,
                    contributorType = FiscalContributorType.AUTONOMO_PF,
                    activity = FiscalActivityType.PROFESIONAL,
                    irpfRegime = IrpfRegime.ED_SIMPLIFICADA,
                    vatRegime = VatRegime.GENERAL,
                    exempt130By70 = false,
                    previousYearNetIncome = 8_500.0,
                    year = 2026
                )
                vm.saveFiscalSetup(setup)
                advanceUntilIdle()
                coVerify(exactly = 1) { repo.saveFiscalSetup(any()) }
                assertEquals(8_500.0, saved.single().previousYearNetIncome!!, 0.001)
                assertNotNull(saved.single().confirmedAt)
            } finally {
                store.clear()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
