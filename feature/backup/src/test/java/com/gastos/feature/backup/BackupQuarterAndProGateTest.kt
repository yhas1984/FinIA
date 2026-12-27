package com.gastos.feature.backup

import android.content.Context
import android.net.Uri
import com.gastos.domain.model.Income
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.repository.BackupDataRepository
import com.gastos.repository.CountryFiscalConfigRepository
import com.gastos.repository.CurrencyPreference
import com.gastos.repository.ManualEntryDefaults
import com.gastos.repository.ManualEntryDefaultsProvider
import com.gastos.repository.PremiumStatusProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import java.io.File
import java.math.BigDecimal

@OptIn(ExperimentalCoroutinesApi::class)
class BackupQuarterAndProGateTest {

    private val dispatcher = StandardTestDispatcher()

    /**
     * El export escribe el fichero en `Dispatchers.IO` (hilo real, fuera del scheduler de test),
     * así que `advanceUntilIdle()` puede devolver antes de que termine. Drenamos scheduler e hilo
     * real hasta que el export acaba, para que ninguna corrutina de `viewModelScope` se reanude en
     * `Dispatchers.Main` después de `Dispatchers.resetMain()` (causa del fallo intermitente de CI).
     */
    private fun TestScope.awaitExportSettled(vm: BackupViewModel, timeoutMs: Long = 5_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (vm.uiState.value.isExporting && System.currentTimeMillis() < deadline) {
            advanceUntilIdle()
            Thread.sleep(5)
        }
        advanceUntilIdle()
    }

    @Before
    fun setup() {}

    @After
    fun tearDown() {}

    @Test
    fun `ticket without VAT is excluded from VatSummaryCalculator`() {
        val period = VatPeriodCalculator.quarter(2026, 4)
        val ticket = Invoice(
            id = 1L,
            fecha = period.startInclusive + 1_000L,
            proveedor = "Parking",
            tipo = InvoiceType.GASTO,
            moneda = "EUR",
            total = 50.0,
            baseImponible = null,
            cuotaIva = null,
            ivaPercent = null
        )
        val summary = VatSummaryCalculator.summary(
            period = period,
            currency = "EUR",
            invoices = listOf(ticket),
            incomes = emptyList(),
            fiscalConfig = null
        )
        assertEquals(0, summary.input.documents)
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.input.base))
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.input.quota))
        assertEquals(1, summary.excluded[VatExclusion.MISSING_TAX_DATA])
    }

    private fun createVm(
        context: Context,
        reportWriter: FinancialReportWriter = mockk(relaxed = true),
        fiscalWriter: FiscalSummaryWriter = mockk(relaxed = true),
        isPro: Boolean = false
    ): BackupViewModel {
        val snapshots = mockk<BackupDataRepository>(relaxed = true)
        coEvery { snapshots.financialSnapshot() } returns mockk(relaxed = true)
        val premiumStatus = mockk<PremiumStatusProvider>()
        every { premiumStatus.isPremium } returns MutableStateFlow(isPro)
        every { premiumStatus.hasStoredLifetimePro } returns MutableStateFlow(false)
        every { premiumStatus.isPurchaseStateKnown } returns MutableStateFlow(true)
        every { premiumStatus.restorePremiumPurchase() } returns Unit
        val currencyPref = mockk<CurrencyPreference>()
        every { currencyPref.defaultCurrency } returns MutableStateFlow("EUR")
        val fiscalRepo = mockk<CountryFiscalConfigRepository>(relaxed = true)
        coEvery { fiscalRepo.getConfigByCountry(any()) } returns null
        val defaults = mockk<ManualEntryDefaultsProvider>()
        coEvery { defaults.manualEntryDefaults() } returns ManualEntryDefaults("EUR", "ES")

        val sheetsExport = mockk<SheetsExportService>(relaxed = true) {
            every { getLastSignedInAccount() } returns null
            every { isSignedIn() } returns false
            every { appearance } returns MutableStateFlow(SheetsAppearanceState())
        }
        val sheetsSync = mockk<SheetsSyncManager>(relaxed = true) {
            every { operations } returns MutableStateFlow(emptyList())
        }

        val cloudPrefs = mockk<CloudBackupPreferences>(relaxed = true) {
            every { status() } returns CloudBackupStatus(false, null, null)
            every { statusFlow } returns MutableStateFlow(CloudBackupStatus(false, null, null))
        }

        return BackupViewModel(
            context = context,
            backupArchiveService = mockk(relaxed = true),
            cloudBackupService = mockk(relaxed = true),
            cloudBackupScheduler = mockk(relaxed = true),
            cloudBackupPreferences = cloudPrefs,
            restoreCoordinator = BackupRestoreCoordinator(),
            sheetsExportService = sheetsExport,
            sheetsSyncManager = sheetsSync,
            invoiceDriveService = mockk(relaxed = true),
            invoiceRepository = mockk(relaxed = true),
            incomeRepository = mockk(relaxed = true),
            productRepository = mockk(relaxed = true),
            premiumStatus = premiumStatus,
            exchangeRateProvider = mockk(relaxed = true),
            currencyPreference = currencyPref,
            reportWriter = reportWriter,
            fiscalSummaryWriter = fiscalWriter,
            fiscalConfigRepository = fiscalRepo,
            manualEntryDefaults = defaults,
            snapshots = snapshots
        )
    }

    @Test
    fun `general CSV exports income and unitemized expenses and rejects empty filters`() = runTest {
        val root = java.nio.file.Files.createTempDirectory("finai-export").toFile()
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = androidx.lifecycle.ViewModelStore()
        try {
            val output = java.io.ByteArrayOutputStream()
            val destination = mockk<Uri>()
            val context = mockk<Context>(relaxed = true) {
                every { cacheDir } returns root
                every { filesDir } returns root
                every { getString(any()) } returns "header"
                every { contentResolver.openOutputStream(destination, "wt") } returns output
            }
            val data = com.gastos.repository.BackupDataset(
                invoices = listOf(Invoice(id = 2, fecha = 1, proveedor = "SyntheticShop", tipo = InvoiceType.GASTO, total = 25.0)),
                products = emptyList(), fiscalConfigs = emptyList(), chatMessages = emptyList(),
                incomes = listOf(Income(id = 1, fecha = 1, concepto = "SyntheticSalary", monto = 1000.0, moneda = "EUR"))
            )
            val writer = FinancialReportWriter(context, mockk { coEvery { financialSnapshot() } returns data },
                mockk { every { defaultCurrency } returns MutableStateFlow("EUR") },
                mockk { every { rates } returns MutableStateFlow(mapOf("EUR" to 1.0)); every { lastUpdated } returns MutableStateFlow(1L) })
            val vm = createVm(context, writer, isPro = true)
            store.put("export", vm)
            advanceUntilIdle()
            fun export(filter: com.gastos.domain.model.ReportFilter): String {
                output.reset()
                vm.reportFilter = filter
                vm.exportToCsv(context, destination)
                awaitExportSettled(vm, 30_000)
                return output.toString("UTF-8")
            }
            val all = com.gastos.domain.model.ReportFilter()
            val salary = export(all.copy(kind = com.gastos.domain.model.DocumentKind.INCOME))
            assertEquals(true, vm.uiState.value.exportResult?.success)
            org.junit.Assert.assertTrue(salary.contains("SyntheticSalary"))
            assertFalse(salary.contains("SyntheticShop"))
            val mixed = export(all)
            org.junit.Assert.assertTrue(mixed.contains("SyntheticSalary") && mixed.contains("SyntheticShop"))
            assertEquals("", export(all.copy(startInclusive = 100)))
            assertEquals(false, vm.uiState.value.exportResult?.success)
        } finally {
            store.clear()
            advanceUntilIdle()
            Dispatchers.resetMain()
            root.deleteRecursively()
        }
    }

    @Test
    fun `exportToCsv blocks non-Pro user without generating ledger`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val context = mockk<Context>(relaxed = true)
            every { context.getString(R.string.fiscal_premium_required) } returns "Pro requerido"
            val reportWriter = mockk<FinancialReportWriter>(relaxed = true)

            val vm = createVm(context = context, reportWriter = reportWriter, isPro = false)
            val store = androidx.lifecycle.ViewModelStore().apply { put("vm", vm) }
            try {
                advanceUntilIdle()

                vm.exportToCsv(context, mockk<Uri>(relaxed = true))
                advanceUntilIdle()

                assertFalse(vm.uiState.value.exportResult?.success ?: true)
                coVerify(exactly = 0) { reportWriter.generateLedger(any(), any()) }
                coVerify(exactly = 0) { reportWriter.generateReport(any(), any(), any(), any()) }
            } finally {
                // Cancelar y drenar el scheduler antes de quitar el Main de test: las
                // reanudaciones de cancelación de viewModelScope se despachan a Dispatchers.Main.
                store.clear()
                advanceUntilIdle()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `setFiscalQuarter followed by exportFiscalSummary exports the requested quarter`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val context = mockk<Context>(relaxed = true)
            val fiscalWriter = mockk<FiscalSummaryWriter>(relaxed = true)
            val tempFile = File.createTempFile("vat_test", ".pdf")
            tempFile.deleteOnExit()
            coEvery { fiscalWriter.generate(any(), any(), any(), any()) } returns tempFile

            val vm = createVm(context = context, fiscalWriter = fiscalWriter, isPro = false)
            val store = androidx.lifecycle.ViewModelStore().apply { put("vm", vm) }
            try {
                advanceUntilIdle()

                vm.setFiscalQuarter(2025, 1)
                vm.exportFiscalSummary(mockk<Uri>(relaxed = true), ReportFormat.PDF)
                advanceUntilIdle()
                awaitExportSettled(vm)

                coVerify(exactly = 1) {
                    fiscalWriter.generate(
                        summary = match { it.period.year == 2025 },
                        labels = any(),
                        format = ReportFormat.PDF,
                        fiscalConfig = any()
                    )
                }
            } finally {
                // Cancelar y drenar el scheduler antes de quitar el Main de test: las
                // reanudaciones de cancelación de viewModelScope se despachan a Dispatchers.Main.
                store.clear()
                advanceUntilIdle()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `previewReport CSV is blocked for non-Pro user`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val context = mockk<Context>(relaxed = true)
            val reportWriter = mockk<FinancialReportWriter>(relaxed = true)
            val vm = createVm(context = context, reportWriter = reportWriter, isPro = false)
            val store = androidx.lifecycle.ViewModelStore().apply { put("vm", vm) }
            try {
                advanceUntilIdle()
                vm.previewReport(context, ReportFormat.CSV)
                advanceUntilIdle()

                assertFalse(vm.uiState.value.exportResult?.success ?: true)
                coVerify(exactly = 0) { reportWriter.generateLedger(any(), any()) }
                coVerify(exactly = 0) { reportWriter.generateReport(any(), any(), any(), any()) }
                coVerify(exactly = 0) { reportWriter.generate(any(), any(), any()) }
            } finally {
                // Cancelar y drenar el scheduler antes de quitar el Main de test: las
                // reanudaciones de cancelación de viewModelScope se despachan a Dispatchers.Main.
                store.clear()
                advanceUntilIdle()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `excludedExpenseMissingVat counts only GASTO invoices with missing tax data, not incomes`() {
        val period = VatPeriodCalculator.quarter(2026, 2)
        val inside = (period.startInclusive + period.endExclusive) / 2
        val expenseMissingVat = Invoice(id = 1L, fecha = inside, proveedor = "Ticket", tipo = InvoiceType.GASTO, total = 50.0, ivaPercent = null)
        val incomeInvoiceMissingVat = Invoice(id = 2L, fecha = inside, proveedor = "Cliente", tipo = InvoiceType.INGRESO, total = 100.0, ivaPercent = null)
        val incomeMissingVat = Income(id = 3L, fecha = inside, concepto = "Ingreso", monto = 200.0, ivaPercent = null)

        val summary = VatSummaryCalculator.summary(
            period = period,
            currency = "EUR",
            invoices = listOf(expenseMissingVat, incomeInvoiceMissingVat),
            incomes = listOf(incomeMissingVat)
        )

        assertEquals(3, summary.excluded[VatExclusion.MISSING_TAX_DATA])
        assertEquals(1, summary.excludedExpenseMissingVat)
    }

    @Test
    fun `formatExportSummarySubtitle shows total equals included plus excluded`() {
        val period = VatPeriodCalculator.quarter(2026, 4)
        val inside = (period.startInclusive + period.endExclusive) / 2
        val includedExpense = Invoice(
            id = 1L, fecha = inside, proveedor = "Gestoria", tipo = InvoiceType.GASTO,
            moneda = "EUR", total = 106.0, baseImponible = 100.0, cuotaIva = 21.0, ivaPercent = 21.0, irpfPercent = 15.0
        )
        val ticket = Invoice(
            id = 2L, fecha = inside, proveedor = "Ticket", tipo = InvoiceType.GASTO,
            moneda = "EUR", total = 50.0, ivaPercent = null
        )
        val foreign = Invoice(
            id = 3L, fecha = inside, proveedor = "USD", tipo = InvoiceType.GASTO,
            moneda = "USD", total = 100.0, ivaPercent = 21.0
        )

        val summaryMixed = VatSummaryCalculator.summary(
            period = period, currency = "EUR",
            invoices = listOf(includedExpense, ticket, foreign), incomes = emptyList()
        )
        assertEquals("T4 2026 · 3 documentos (1 incluido · 2 excluidos)", formatExportSummarySubtitle(summaryMixed))

        val summarySingle = VatSummaryCalculator.summary(
            period = period, currency = "EUR",
            invoices = listOf(includedExpense), incomes = emptyList()
        )
        assertEquals("T4 2026 · 1 documento", formatExportSummarySubtitle(summarySingle))
    }

    @Test
    fun `a stored pro without Play confirmation never opens the purchase dialog`() {
        // Compra guardada sin confirmar: se verifica/restaura, nunca se compra.
        assertEquals(PremiumDataGate.VERIFY, premiumDataGate(false, true, false))
        // Play respondió que no hay compra: ya se puede ofrecer comprar.
        assertEquals(PremiumDataGate.BUY, premiumDataGate(false, false, true))
        // Caché fría de un usuario sin compra guardada: tampoco se compra aún.
        assertEquals(PremiumDataGate.VERIFY, premiumDataGate(false, false, false))
        // Pro confirmado por Play: se abre Sheets/Drive.
        assertEquals(PremiumDataGate.ALLOW, premiumDataGate(true, false, true))
        // Pro guardado y Play aún sin responder: se espera aunque isPremium venga de caché.
        assertEquals(PremiumDataGate.VERIFY, premiumDataGate(true, true, false))
    }
}
