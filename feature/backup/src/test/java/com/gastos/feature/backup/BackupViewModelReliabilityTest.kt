package com.gastos.feature.backup

import android.content.Context
import com.gastos.domain.model.*
import com.gastos.repository.*
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class BackupViewModelReliabilityTest {
    private fun premiumMock(isPro: Boolean = false): PremiumStatusProvider = mockk {
        every { isPremium } returns MutableStateFlow(isPro)
        every { hasStoredLifetimePro } returns MutableStateFlow(false)
        every { isPurchaseStateKnown } returns MutableStateFlow(true)
        every { restorePremiumPurchase() } returns Unit
    }

    @Test fun `successful backup followed by list failure remains a successful backup`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val context = mockk<Context>(relaxed=true)
            every { context.getString(any()) } answers { "message-${firstArg<Int>()}" }
            every { context.getString(any(),any()) } answers { "saved" }
            val status = MutableStateFlow(CloudBackupStatus(false,null,null))
            val preferences = mockk<CloudBackupPreferences>(relaxed=true)
            every { preferences.status() } answers { status.value }
            every { preferences.statusFlow } returns status
            every { preferences.recordSuccess(any(), any()) } answers { status.value = CloudBackupStatus(false,123L,null) }
            val cloud = mockk<CloudBackupService>()
            coEvery { cloud.createBackup() } returns CloudBackupInfo("file","copy",123,20,BackupPreview(123,"test",15,1,0,0,0))
            coEvery { cloud.listBackups() } throws java.io.IOException("synthetic list failure")
            val export = mockk<SheetsExportService>(relaxed=true)
            every { export.appearance } returns MutableStateFlow(SheetsAppearanceState())
            every { export.getLastSignedInAccount() } returns null
            val sync = mockk<SheetsSyncManager>(relaxed=true)
            every { sync.operations } returns MutableStateFlow(emptyList())
            val model = BackupViewModel(context,mockk(relaxed=true),cloud,mockk(relaxed=true),preferences,
                BackupRestoreCoordinator(),export,sync,mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),
                premiumMock(), mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true))
            val store = androidx.lifecycle.ViewModelStore().apply { put("vm", model) }
            try {
                advanceUntilIdle()
                model.createCloudBackupNow()
                advanceUntilIdle()
                assertTrue(model.uiState.value.backupResult!!.success)
                assertEquals(123L,model.uiState.value.cloudBackupStatus.lastSuccessAt)
                assertNotNull(model.uiState.value.cloudListError)
                assertNull(model.uiState.value.error)
                verify(exactly=0) { preferences.recordError(any(), any()) }
            } finally { store.clear() }
        } finally { Dispatchers.resetMain() }
    }
    @Test fun `confirmed Spanish setup keeps the quarter block even when the general country differs`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val context = mockk<Context>(relaxed = true)
            val prefs = mockk<CloudBackupPreferences>(relaxed = true) {
                every { status() } returns CloudBackupStatus(false, null, null)
                every { statusFlow } returns MutableStateFlow(CloudBackupStatus(false, null, null))
            }
            val export = mockk<SheetsExportService>(relaxed = true) {
                every { appearance } returns MutableStateFlow(SheetsAppearanceState())
                every { getLastSignedInAccount() } returns null
            }
            val sync = mockk<SheetsSyncManager>(relaxed = true) {
                every { operations } returns MutableStateFlow(emptyList())
            }
            val currency = mockk<CurrencyPreference> {
                every { defaultCurrency } returns MutableStateFlow("EUR")
            }
            val defaults = mockk<ManualEntryDefaultsProvider> {
                coEvery { manualEntryDefaults() } returns ManualEntryDefaults("MXN", "MX")
            }
            val mexico = CountryFiscalConfig("MX", "México", tipoPeriodo = TaxPeriodType.QUARTERLY)
            val fiscalConfigs = mockk<CountryFiscalConfigRepository> {
                coEvery { getConfigByCountry("MX") } returns mexico
            }
            val dataset = BackupDataset(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
            val snapshots = mockk<BackupDataRepository> {
                coEvery { financialSnapshot() } returns dataset
            }
            val setup = SpanishFiscalSetup(
                country = "ES", territory = FiscalTerritory.COMUN, indirectTerritory = FiscalTerritory.COMUN,
                contributorType = FiscalContributorType.AUTONOMO_PF, activity = FiscalActivityType.PROFESIONAL,
                irpfRegime = IrpfRegime.ED_NORMAL, vatRegime = VatRegime.GENERAL,
                year = 2026, confirmedAt = 1L
            )
            val fiscalProfile = mockk<FiscalProfilePreference> {
                every { fiscalProfile } returns MutableStateFlow(FiscalProfilePreference.ES_AUTONOMO)
                every { fiscalSetup } returns MutableStateFlow(setup)
            }
            val model = BackupViewModel(context, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                prefs, BackupRestoreCoordinator(), export, sync, mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true),
                premiumMock(), mockk(relaxed = true),
                currency, mockk(relaxed = true), mockk(relaxed = true), fiscalConfigs, defaults, snapshots,
                fiscalProfilePreference = fiscalProfile)
            val store = androidx.lifecycle.ViewModelStore().apply { put("vm", model) }
            try {
                advanceUntilIdle()
                assertEquals("MX", model.uiState.value.fiscalConfig?.paisCodigo)
                val quarter = model.uiState.value.fiscalSummary?.quarter
                assertNotNull(quarter)
                assertTrue(quarter!!.supports303)
                assertTrue(quarter.supports130)
            } finally {
                store.clear()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun `linked workbook opens immediately and a double tap waits for one remote sync`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val account = mockk<com.google.android.gms.auth.api.signin.GoogleSignInAccount>(relaxed=true) { every { id } returns "test-account" }
            val export = mockk<SheetsExportService>(relaxed=true) {
                every { appearance } returns MutableStateFlow(SheetsAppearanceState())
                every { getLastSignedInAccount() } returns account
                every { isSignedIn() } returns true
            }
            val sync = mockk<SheetsSyncManager>(relaxed=true) {
                every { operations } returns MutableStateFlow(emptyList())
                every { isEnabled(account) } returns true
                every { getStoredId(account) } returns "existing-book"
            }
            val status = CloudBackupStatus(false,null,null)
            val prefs = mockk<CloudBackupPreferences>(relaxed=true) {
                every { status() } returns status
                every { statusFlow } returns MutableStateFlow(status)
            }
            val model = BackupViewModel(mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),prefs,
                BackupRestoreCoordinator(),export,sync,mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),
                premiumMock(),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true))
            val store = androidx.lifecycle.ViewModelStore().apply { put("vm", model) }
            try {
                advanceUntilIdle()
                model.clearSheetsResult()
                assertEquals("https://docs.google.com/spreadsheets/d/existing-book/edit",model.uiState.value.sheetsUrl)
                assertTrue(model.uiState.value.hasSheetLink)
                coVerify(exactly=0) { export.exportToSheets(any(),any(),any(),any(),any()) }
                coEvery { sync.syncChanges() } coAnswers { kotlinx.coroutines.delay(1_000); 0 }
                model.exportToSheets()
                model.exportToSheets()
                runCurrent()
                assertTrue(model.uiState.value.isExportingSheets)
                assertFalse(model.uiState.value.sheetsSynced)
                advanceUntilIdle()
                assertFalse(model.uiState.value.isExportingSheets)
                assertTrue(model.uiState.value.sheetsSynced)
                coVerify(exactly=1) { sync.syncChanges() }
                coVerify(exactly=0) { export.exportToSheets(any(),any(),any(),any(),any()) }
            } finally { store.clear() }
        } finally { Dispatchers.resetMain() }
    }

    private fun buildFiscalBackupModel(
        setup: SpanishFiscalSetup,
        config: CountryFiscalConfig,
        userProfileMode: UserProfileMode? = UserProfileMode.AUTONOMO,
        noticeSeen: Boolean = false,
        dataset: BackupDataset = BackupDataset(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    ): Pair<BackupViewModel, FiscalProfilePreference> {
        val context = mockk<Context>(relaxed = true)
        val prefs = mockk<CloudBackupPreferences>(relaxed = true) {
            every { status() } returns CloudBackupStatus(false, null, null)
            every { statusFlow } returns MutableStateFlow(CloudBackupStatus(false, null, null))
        }
        val export = mockk<SheetsExportService>(relaxed = true) {
            every { appearance } returns MutableStateFlow(SheetsAppearanceState())
            every { getLastSignedInAccount() } returns null
        }
        val sync = mockk<SheetsSyncManager>(relaxed = true) {
            every { operations } returns MutableStateFlow(emptyList())
        }
        val currency = mockk<CurrencyPreference> {
            every { defaultCurrency } returns MutableStateFlow("EUR")
        }
        val defaults = mockk<ManualEntryDefaultsProvider> {
            coEvery { manualEntryDefaults() } returns ManualEntryDefaults("EUR", config.paisCodigo)
        }
        val fiscalConfigs = mockk<CountryFiscalConfigRepository> {
            coEvery { getConfigByCountry(config.paisCodigo) } returns config
        }
        val snapshots = mockk<BackupDataRepository> {
            coEvery { financialSnapshot() } returns dataset
        }
        val profilePref = mockk<UserProfileModePreference> {
            every { this@mockk.userProfileMode } returns MutableStateFlow(userProfileMode)
        }
        var seen = noticeSeen
        val fiscalProfile = mockk<FiscalProfilePreference>(relaxed = true) {
            every { fiscalProfile } returns MutableStateFlow(FiscalProfilePreference.value(userProfileMode, setup))
            every { fiscalSetup } returns MutableStateFlow(setup)
            coEvery { fiscalSetupNoticeSeen() } answers { seen }
            coEvery { markFiscalSetupNoticeSeen() } answers { seen = true }
        }
        val model = BackupViewModel(
            context, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            prefs, BackupRestoreCoordinator(), export, sync, mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true),
            premiumMock(), mockk(relaxed = true),
            currency, mockk(relaxed = true), mockk(relaxed = true), fiscalConfigs, defaults, snapshots,
            userProfileModePreference = profileProfileOr(profilePref),
            fiscalProfilePreference = fiscalProfile
        )
        return model to fiscalProfile
    }

    private fun profileProfileOr(pref: UserProfileModePreference) = pref

    @Test fun `unconfirmed setup exposes quarter notice and unconfirmed block without models`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val es = CountryFiscalConfig("ES", "España", tipoPeriodo = TaxPeriodType.QUARTERLY)
            val (model, fiscalProfile) = buildFiscalBackupModel(SpanishFiscalSetup(), es, noticeSeen = false)
            val store = androidx.lifecycle.ViewModelStore().apply { put("vm", model) }
            try {
                advanceUntilIdle()
                val quarter = model.uiState.value.fiscalSummary?.quarter
                assertNotNull(quarter)
                assertFalse(quarter!!.setupConfirmed)
                assertFalse(quarter.supports303)
                assertFalse(quarter.supports130)
                assertNotNull(quarter.setupWarning)
                assertTrue(model.uiState.value.showFiscalSetupNotice)
                model.dismissFiscalSetupNotice()
                advanceUntilIdle()
                assertFalse(model.uiState.value.showFiscalSetupNotice)
                coVerify(exactly = 1) { fiscalProfile.markFiscalSetupNoticeSeen() }
            } finally { store.clear() }
        } finally { Dispatchers.resetMain() }
    }

    @Test fun `confirmed unsupported Spanish setup exposes specific warning without models`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val es = CountryFiscalConfig("ES", "España", tipoPeriodo = TaxPeriodType.QUARTERLY)
            val setup = SpanishFiscalSetup(
                country = "ES", territory = FiscalTerritory.CANARIAS, indirectTerritory = FiscalTerritory.CANARIAS,
                contributorType = FiscalContributorType.AUTONOMO_PF, activity = FiscalActivityType.PROFESIONAL,
                irpfRegime = IrpfRegime.ED_SIMPLIFICADA, vatRegime = VatRegime.GENERAL,
                year = 2026, confirmedAt = 1L
            )
            val (model, _) = buildFiscalBackupModel(setup, es)
            val store = androidx.lifecycle.ViewModelStore().apply { put("vm", model) }
            try {
                advanceUntilIdle()
                val quarter = model.uiState.value.fiscalSummary?.quarter
                assertNotNull(quarter)
                assertTrue(quarter!!.setupConfirmed)
                assertFalse(quarter.supports303)
                assertFalse(quarter.supports130)
                assertTrue(quarter.setupWarning!!.contains("IGIC"))
                assertFalse(model.uiState.value.showFiscalSetupNotice)
            } finally { store.clear() }
        } finally { Dispatchers.resetMain() }
    }

    @Test fun `monthly country with confirmed Spanish setup computes matching quarter and previous year income`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val mexicoMonthly = CountryFiscalConfig("MX", "México", tipoPeriodo = TaxPeriodType.MONTHLY)
            val setup = SpanishFiscalSetup(
                country = "ES", territory = FiscalTerritory.COMUN, indirectTerritory = FiscalTerritory.COMUN,
                contributorType = FiscalContributorType.AUTONOMO_PF, activity = FiscalActivityType.PROFESIONAL,
                irpfRegime = IrpfRegime.ED_SIMPLIFICADA, vatRegime = VatRegime.GENERAL,
                previousYearNetIncome = 8_500.0, year = 2026, confirmedAt = 1L
            )
            val (model, _) = buildFiscalBackupModel(setup, mexicoMonthly)
            val store = androidx.lifecycle.ViewModelStore().apply { put("vm", model) }
            try {
                advanceUntilIdle()
                model.setFiscalPeriod(2026, 6)
                advanceUntilIdle()
                val quarter = model.uiState.value.fiscalSummary?.quarter
                assertNotNull(quarter)
                assertEquals(2, quarter!!.period.quarter)
                assertEquals(java.math.BigDecimal("100.00"), quarter.v130.minoracion13)
                assertFalse(quarter.v130.needsPreviousYearIncome)
            } finally { store.clear() }
        } finally { Dispatchers.resetMain() }
    }

    @Test fun `active 303 aligns headline summary with deductible 50 percent and excludes ticket while Canarias keeps raw VAT`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val es = CountryFiscalConfig("ES", "España", tipoPeriodo = TaxPeriodType.QUARTERLY)
            val madrid = java.util.TimeZone.getTimeZone("Europe/Madrid")
            val q4Date = java.util.Calendar.getInstance(madrid).apply { clear(); set(2026, 11, 6, 12, 0, 0) }.timeInMillis
            val income = com.gastos.domain.model.Income(
                id = 1, fecha = q4Date, concepto = "Consultoria_E2E", monto = 1_060.0, moneda = "EUR",
                activityScope = com.gastos.domain.model.FiscalActivity.BUSINESS,
                vatTreatment = com.gastos.domain.model.TaxTreatment.TAXABLE,
                taxes = listOf(com.gastos.domain.model.DocumentTax("IVA", 21.0, 1_000.0, 210.0, com.gastos.domain.model.TaxTreatment.TAXABLE))
            )
            val repsol = com.gastos.domain.model.Invoice(
                id = 2, fecha = q4Date, proveedor = "Repsol_E2E", tipo = com.gastos.domain.model.InvoiceType.GASTO,
                moneda = "EUR", total = 121.0, baseImponible = 100.0, cuotaIva = 21.0, ivaPercent = 21.0,
                activityScope = com.gastos.domain.model.FiscalActivity.BUSINESS,
                vatTreatment = com.gastos.domain.model.TaxTreatment.TAXABLE,
                vatDeductible = com.gastos.domain.model.VatDeductible.YES, vatDeductiblePct = 50,
                documentKind = com.gastos.domain.model.InvoiceDocumentKind.COMPLETA
            )
            val cafe = com.gastos.domain.model.Invoice(
                id = 3, fecha = q4Date, proveedor = "Cafe_Ticket_E2E", tipo = com.gastos.domain.model.InvoiceType.GASTO,
                moneda = "EUR", total = 24.2, baseImponible = 20.0, cuotaIva = 4.2, ivaPercent = 21.0,
                activityScope = com.gastos.domain.model.FiscalActivity.BUSINESS,
                vatTreatment = com.gastos.domain.model.TaxTreatment.TAXABLE,
                vatDeductible = com.gastos.domain.model.VatDeductible.NO,
                documentKind = com.gastos.domain.model.InvoiceDocumentKind.TICKET
            )
            val dataset = BackupDataset(listOf(repsol, cafe), emptyList(), listOf(income), emptyList(), emptyList())
            val comunSetup = SpanishFiscalSetup(
                country = "ES", territory = FiscalTerritory.COMUN, indirectTerritory = FiscalTerritory.COMUN,
                contributorType = FiscalContributorType.AUTONOMO_PF, activity = FiscalActivityType.PROFESIONAL,
                irpfRegime = IrpfRegime.ED_SIMPLIFICADA, vatRegime = VatRegime.GENERAL, year = 2026, confirmedAt = 1L
            )
            val (comunModel, _) = buildFiscalBackupModel(comunSetup, es, dataset = dataset)
            val comunStore = androidx.lifecycle.ViewModelStore().apply { put("vm", comunModel) }
            try {
                comunModel.setFiscalPeriod(2026, 12)
                advanceUntilIdle()
                val summary = comunModel.uiState.value.fiscalSummary!!
                assertTrue(summary.alignedWith303)
                assertEquals(java.math.BigDecimal("210.00"), summary.output.quota)
                assertEquals(java.math.BigDecimal("10.50"), summary.input.quota)
                assertEquals(java.math.BigDecimal("199.50"), summary.result)
                assertEquals(summary.quarter!!.v303.result71, summary.result)
            } finally { comunStore.clear() }

            val canariasSetup = comunSetup.copy(territory = FiscalTerritory.CANARIAS, indirectTerritory = FiscalTerritory.CANARIAS)
            val (canariasModel, _) = buildFiscalBackupModel(canariasSetup, es, dataset = dataset)
            val canariasStore = androidx.lifecycle.ViewModelStore().apply { put("vm", canariasModel) }
            try {
                canariasModel.setFiscalPeriod(2026, 12)
                advanceUntilIdle()
                val summary = canariasModel.uiState.value.fiscalSummary!!
                assertFalse(summary.alignedWith303)
                assertEquals(java.math.BigDecimal("210.00"), summary.output.quota)
                assertEquals(java.math.BigDecimal("25.20"), summary.input.quota)
                assertEquals(java.math.BigDecimal("184.80"), summary.result)
            } finally { canariasStore.clear() }
        } finally { Dispatchers.resetMain() }
    }
}
