package com.gastos.feature.backup

import android.content.Context
import com.gastos.domain.model.*
import com.gastos.repository.BackupDataRepository
import com.gastos.repository.BackupDataset
import com.gastos.repository.CurrencyPreference
import com.gastos.repository.ExchangeRateProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FiscalBookAuditTest {
    private val standard: SpanishFiscalSetup = SpanishFiscalSetup(
        country = "ES", territory = FiscalTerritory.COMUN, indirectTerritory = FiscalTerritory.COMUN,
        contributorType = FiscalContributorType.AUTONOMO_PF, activity = FiscalActivityType.PROFESIONAL,
        irpfRegime = IrpfRegime.ED_NORMAL, vatRegime = VatRegime.GENERAL,
        previousYearNetIncome = 20000.0, exempt130By70 = false, confirmedAt = 1L
    )
    private val simple: SpanishFiscalSetup = standard.copy(irpfRegime = IrpfRegime.ED_SIMPLIFICADA)
    private val profile: SheetsFiscalProfile = SheetsFiscalProfile.ES_AUTONOMO
    private val conversion: SheetsSchema.ConversionSnapshot = SheetsSchema.ConversionSnapshot(
        "EUR", SheetsSchema.LocaleCode.ES, object : ExchangeRateProvider {
            override val rates: MutableStateFlow<Map<String, Double>> = MutableStateFlow(mapOf("EUR" to 1.0))
            override val lastUpdated: MutableStateFlow<Long?> = MutableStateFlow(null)
            override suspend fun refresh(): Unit = Unit
            override fun convert(amount: Double, from: String, to: String): Double? = amount.takeIf { from == to }
        }
    )
    private fun day(month: Int, year: Int = 2026): Long =
        LocalDate.of(year, month, 1).atStartOfDay(ZoneId.of("Europe/Madrid")).toInstant().toEpochMilli()
    private fun sale(month: Int = 1, amount: Double = 1000.0): Income = Income(
        fecha = day(month), concepto = "Service", monto = amount * 1.21, ivaPercent = 21.0,
        activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
        withholdingState = WithholdingState.KNOWN,
        taxes = listOf(DocumentTax("IVA", 21.0, amount, amount * 0.21, TaxTreatment.TAXABLE))
    )
    private fun expense(): Invoice = Invoice(fecha = day(1), tipo = InvoiceType.GASTO, proveedor = "Vendor",
        baseImponible = 100.0, cuotaIva = 21.0, ivaPercent = 21.0, total = 121.0,
        activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
        withholdingState = WithholdingState.KNOWN, documentKind = InvoiceDocumentKind.COMPLETA,
        vatDeductible = VatDeductible.YES)
    private fun calculate(
        sales: List<Income> = emptyList(),
        purchases: List<Invoice> = emptyList(),
        inputs: FiscalManualInputs = FiscalManualInputs(2026, 1),
        setup: SpanishFiscalSetup = standard
    ): QuarterFiscalSummary = SpanishFiscalEngine.calculate(
        inputs.year, inputs.quarter, purchases, sales, inputs, setup
    )
    private fun checkMoney(expected: String, actual: BigDecimal): Unit =
        assertEquals(BigDecimal(expected).setScale(2), actual.setScale(2))
    private fun exemptSale(): Income = sale().copy(
        monto = 850.0, totalDevengado = 1000.0, totalNeto = 850.0,
        ivaPercent = 0.0, irpfPercent = 15.0, vatTreatment = TaxTreatment.EXEMPT,
        taxes = emptyList(), evidence = DocumentEvidence(ScannedDocument(
            kind = "factura_emitida", taxBase = 1000.0, withholdingAmount = 150.0
        ))
    )
    @Test fun checkFixture(): Unit {
        val result: QuarterFiscalSummary = calculate(listOf(sale(12, 200.0)),
            listOf(expense().copy(fecha = day(12))), FiscalManualInputs(2026,4),
            simple.copy(previousYearNetIncome = null))
        checkMoney("21", result.v303.result71)
        checkMoney("18", result.v130.result19)
        assertEquals(true, result.v130.needsPreviousYearIncome)
    }
    @Test fun checkMadridBoundary(): Unit {
        val sales: List<Income> = listOf(sale(4), sale(4).copy(fecha = day(4)-1))
        checkMoney("210", calculate(sales).v303.outputQuota)
        val q2: QuarterFiscalSummary = calculate(sales, inputs = FiscalManualInputs(2026,2))
        checkMoney("210", q2.v303.outputQuota)
        checkMoney("2000", q2.v130.income01)
    }
    @Test fun checkCompensation(): Unit {
        val vat: Fiscal303 = calculate(listOf(sale()), listOf(expense()),
            FiscalManualInputs(2026,1,vatCompensation = BigDecimal("200"))).v303
        checkMoney("189", vat.applied78)
        checkMoney("11", vat.pending87)
        checkMoney("0", vat.result71)
    }
    @Test fun checkPartialUse(): Unit {
        val record: Invoice = expense().copy(vatDeductiblePct = 50, irpfDeductiblePct = 0)
        val result: QuarterFiscalSummary = calculate(purchases = listOf(record))
        checkMoney("10.50", result.v303.inputTotal)
        checkMoney("0", result.v130.expenses02)
    }
    @Test fun checkBox13Thresholds(): Unit {
        val limits: List<Double> = listOf(-1.0,9000.0,9000.01,10000.0,10000.01,11000.0,11000.01,12000.0,12000.01)
        val expected: List<String> = listOf("100","100","75","75","50","50","25","25","0")
        limits.forEachIndexed { index, prior ->
            checkMoney(expected[index], calculate(setup = standard.copy(previousYearNetIncome = prior)).v130.minoracion13)
        }
    }
    @Test fun checkAnnualExpenseCap(): Unit {
        val result: QuarterFiscalSummary = calculate(listOf(sale(12,40000.0)),
            inputs = FiscalManualInputs(2026,4), setup = simple)
        checkMoney("3000", result.v130.expenses02)
    }
    @Test fun checkProfessionalExemption(): Unit {
        val result: QuarterFiscalSummary = calculate(listOf(sale()), setup = standard.copy(exempt130By70 = true))
        assertEquals(true, result.supports303)
        assertEquals(false, result.supports130)
        assertEquals(false, TrimestresSheet.rows(result).any { it.first() == "130" })
    }
    @Test fun checkOutOfScope(): Unit {
        val result: QuarterFiscalSummary = calculate(listOf(sale().copy(moneda = "USD"),
            sale().copy(activityScope = FiscalActivity.PERSONAL), sale().copy(needsBaseReview = true)))
        checkMoney("0", result.v303.outputQuota)
        checkMoney("0", result.v130.income01)
        assertEquals(true, result.warnings.size >= 2)
    }
    @Test fun checkPriorAmortizationHistory(): Unit {
        val reports: List<QuarterFiscalSummary> = fiscalYearSummaries(2026, emptyList(), listOf(sale(),sale(4)), standard) { y,q ->
            FiscalManualInputs(y,q,amortizations = if(q == 1) BigDecimal.ZERO else BigDecimal("100"))
        }
        checkMoney("200", reports[0].v130.result07)
        checkMoney("380", reports[1].v130.rate04)
        checkMoney("180", reports[1].v130.result19)
    }
    @Test fun checkManualPaymentDoesNotAlterAuto(): Unit {
        val result: Fiscal130 = calculate(listOf(sale(),sale(4)),
            inputs = FiscalManualInputs(2026,2,previous130Payments = BigDecimal("150"))).v130
        checkMoney("150", result.previous05)
        checkMoney("200", result.previous05Automatic)
    }
    @Test fun checkFirstQuarterNoPriorPayments(): Unit {
        val result: Fiscal130 = calculate(listOf(sale()),
            inputs = FiscalManualInputs(2026,1,previous130Payments = BigDecimal("80"))).v130
        checkMoney("200", result.result19)
    }
    @Test fun checkFirstQuarterNoPriorNegatives(): Unit {
        val result: Fiscal130 = calculate(listOf(sale()),
            inputs = FiscalManualInputs(2026,1,prior130NegativeBalance = BigDecimal("80"))).v130
        checkMoney("200", result.result19)
    }
    @Test fun checkExemptWithholding(): Unit {
        val record: Income = exemptSale()
        val exported: List<Any> = SheetsSchema.incomeRow(record, conversion, profile)
        assertEquals(150.0, exported[31])
        val result: Fiscal130 = calculate(listOf(record)).v130
        checkMoney("1000", result.income01)
        checkMoney("50", result.result19)
    }
    @Test fun checkMixedInvoiceBase(): Unit {
        val record: Income = sale().copy(monto = 1710.0, taxes = sale().taxes +
            DocumentTax("IVA",0.0,500.0,0.0,TaxTreatment.EXEMPT))
        val result: QuarterFiscalSummary = calculate(listOf(record))
        assertEquals(1500.0, SheetsSchema.incomeRow(record, conversion, profile)[28])
        checkMoney("210", result.v303.outputQuota)
        checkMoney("500", result.v303.exemptBase)
        checkMoney("1500", result.v130.income01)
    }
    @Test fun checkUnknownExpenseMatchesWarning(): Unit {
        val result: QuarterFiscalSummary = calculate(purchases = listOf(expense().copy(documentKind = InvoiceDocumentKind.UNKNOWN)))
        checkMoney("0", result.v303.inputTotal)
        assertEquals(true, result.warnings.isNotEmpty())
    }
    @Test fun checkUnknownSaleMatchesWarning(): Unit {
        val result: QuarterFiscalSummary = calculate(listOf(sale().copy(vatTreatment = TaxTreatment.UNKNOWN)))
        checkMoney("0", result.v130.income01)
        assertEquals(true, result.warnings.isNotEmpty())
    }
    @Test fun checkNoBaseIfNoDeductibleVat(): Unit {
        val vat: Fiscal303 = calculate(purchases = listOf(expense().copy(vatDeductiblePct = 0))).v303
        checkMoney("0", vat.inputTotal)
        checkMoney("0", vat.boxes.getValue("28"))
    }
    @Test fun checkDeductionPercentageLimit(): Unit {
        val result: Fiscal130 = calculate(listOf(sale(12,10000.0)),
            inputs = FiscalManualInputs(2026,4,hardToJustifyAdjustment = BigDecimal("1000")), setup = simple).v130
        checkMoney("1000", result.expenses02)
    }
    @Test fun checkAnnualWarningPersists(): Unit {
        val result: QuarterFiscalSummary = calculate(listOf(sale().copy(needsBaseReview = true), sale(4)),
            inputs = FiscalManualInputs(2026,2))
        checkMoney("1000", result.v130.income01)
        assertEquals(true, result.warnings.any { it.contains("revisar base") })
    }
    @Test fun checkPartialRowsDiffer(): Unit {
        val record: Invoice = expense()
        val partial: Invoice = record.copy(vatDeductiblePct = 50, irpfDeductiblePct = 0)
        assertEquals(false, SheetsSchema.expenseRow(record, conversion, profile) ==
            SheetsSchema.expenseRow(partial, conversion, profile))
    }
    @Test fun checkSaleScopeVisible(): Unit {
        val income: Income = sale()
        assertEquals(false, SheetsSchema.incomeRow(income, conversion, profile) ==
            SheetsSchema.incomeRow(income.copy(activityScope = FiscalActivity.PERSONAL), conversion, profile))
    }
    @Test fun checkPriorYearNotReused(): Unit {
        val record: Income = sale().copy(fecha = day(1,2027))
        val result: QuarterFiscalSummary = calculate(listOf(record), inputs = FiscalManualInputs(2027,1),
            setup = standard.copy(year = 2026, previousYearNetIncome = 8900.0))
        assertEquals(true, !result.supports130 || result.v130.needsPreviousYearIncome)
    }
    @Test fun checkNewBusinessRate2027(): Unit {
        val record: Income = sale().copy(fecha = day(1,2027))
        // First activity began in 2027. Confirm no activity in the reference period.
        val result: QuarterFiscalSummary = calculate(listOf(record), inputs = FiscalManualInputs(2027,1),
            setup = standard.copy(year = 2027, previousYearNetIncome = 0.0, turnover2025 = ReferenceTurnover.NO_ACTIVITY))
        assertEquals(true, result.supports130)
        checkMoney("190", result.v130.rate04)
    }
    @Test fun checkFutureDocumentsInAppAndBook(): Unit {
        val sales: List<Income> = listOf(sale(2))
        val book: QuarterFiscalSummary = fiscalBookSummary(emptyList(), sales, null, standard, day(1))
        val screen = SpanishFiscalEngine.calculate(2026, 1, emptyList(), sales, setup = standard, cutoff = day(1))
        checkMoney("0", book.v303.outputQuota)
        checkMoney("0", screen.v303.outputQuota)
    }
    @Test fun checkNoUnallocatedQuota(): Unit {
        val atypical: Income = sale().copy(monto = 1050.0, ivaPercent = 5.0,
            taxes = listOf(DocumentTax("IVA",5.0,1000.0,50.0,TaxTreatment.TAXABLE)))
        val vat: Fiscal303 = calculate(listOf(atypical)).v303
        checkMoney("0", vat.outputQuota - vat.lines.sumOf { it.quota })
    }
    private fun manualSale(base: BigDecimal, rate: Int): Income {
        val vat: BigDecimal = base.multiply(BigDecimal(rate)).movePointLeft(2)
            .setScale(2, java.math.RoundingMode.HALF_UP)
        return sale().copy(ivaPercent = rate.toDouble(), taxes = emptyList(),
            monto = (base + vat).toDouble(), evidence = DocumentEvidence(
                ScannedDocument(taxBase = base.toDouble(), vatAmount = vat.toDouble(), vatPercent = rate.toDouble())))
    }
    @Test fun checkCentRounding(): Unit {
        val record: Income = manualSale(BigDecimal("19.99"), 21)
        val vat: Fiscal303 = calculate(listOf(record)).v303
        assertEquals(21.0, SheetsSchema.incomeRow(record, conversion, profile)[29])
        checkMoney("4.20", vat.outputQuota)
        checkMoney("4.20", vat.boxes.getValue("09"))
    }
    @Test fun checkDeclaredVatRateSweep(): Unit {
        val counts: List<Int> = listOf(4, 10, 21).map { rate ->
            (100..10000).count { cents ->
                val base: BigDecimal = BigDecimal(cents).movePointLeft(2)
                val record: Income = manualSale(base,rate)
                val component: VatSummaryCalculator.Component = VatSummaryCalculator.incomeComponents(record).taxable.single()
                component.rate.compareTo(BigDecimal(rate)) != 0
            }
        }
        assertEquals(listOf(0,0,0), counts)
    }
    private val labels: FiscalSummaryLabels = FiscalSummaryLabels(
        title = "Summary", period = "Period", country = "Country", currency = "Currency",
        outputBlock = "Output", inputBlock = "Input", rate = "Rate", base = "Base",
        quota = "VAT", documents = "Documents", outputTotal = "Total output",
        inputTotal = "Total input", result = "Net", resultToPay = "Payable",
        resultToOffset = "Credit", resultZero = "Zero", resultZeroWithExcluded = "Partial",
        irpfWithheld = "Withheld", irpfPaid = "Paid", excludedTitle = "Excluded",
        excludedForeignCurrency = "FX", excludedMissingTaxData = "No VAT",
        excludedMissingRate = "Missing rate", excludedExempt = "Exempt", disclaimer = "Disclaimer",
        deadline = "Deadline", empty = "Empty"
    )
    private fun csv(setup: SpanishFiscalSetup): List<List<String>> {
        val sales: List<Income> = listOf(sale())
        val result: QuarterFiscalSummary = calculate(sales, setup = setup)
        val summary: FiscalSummary = VatSummaryCalculator.summary(result.period,"EUR",emptyList(),sales)
        return FiscalSummaryText.csvRows(summary.alignedWithQuarter(result), labels)
    }
    @Test fun checkCsvExemption(): Unit {
        val rows: List<List<String>> = csv(standard.copy(exempt130By70 = true))
        assertEquals(false, rows.any { it.firstOrNull()?.startsWith("130 ") == true })
    }
    @Test fun checkCsvDisabled(): Unit {
        val rows: List<List<String>> = csv(SpanishFiscalSetup())
        assertEquals(false, rows.any { it.firstOrNull()?.startsWith("303 ") == true })
    }
    @Test fun checkSummaryCurrency(): Unit {
        val sales: List<Income> = listOf(sale())
        val result: QuarterFiscalSummary = calculate(sales)
        val summary: FiscalSummary = VatSummaryCalculator.summary(result.period,"USD",emptyList(),sales)
            .alignedWithQuarter(result)
        assertEquals(false, summary.currency == "USD" && summary.result.compareTo(BigDecimal("210")) == 0)
    }
    @Test fun checkForeignAndPrivateSalesStayOutOfVat(): Unit {
        val sales: List<Income> = listOf(sale().copy(moneda = "USD"),sale().copy(activityScope = FiscalActivity.PERSONAL),sale())
        val report: QuarterFiscalSummary = calculate(sales)
        checkMoney("210", report.v303.outputQuota)
        checkMoney("1000", report.v130.income01)
    }
    @Test fun checkZeroAndExemptKeptSeparate(): Unit {
        val zero: Income = sale().copy(monto = 250.0, taxes = emptyList(),
            vatTreatment = TaxTreatment.ZERO_RATED, ivaPercent = 0.0)
        val result: Fiscal303 = calculate(listOf(exemptSale(),zero)).v303
        checkMoney("0", result.outputQuota)
        checkMoney("250", result.boxes.getValue("150"))
        checkMoney("1000", result.exemptBase)
    }
    @Test fun checkPaymentChainWithoutAdjustments(): Unit {
        val reports: List<QuarterFiscalSummary> = fiscalYearSummaries(2026,emptyList(),
            listOf(sale(), sale(4), sale(7), sale(10)),standard) { year, quarter -> FiscalManualInputs(year,quarter) }
        reports.forEachIndexed { index, report ->
            checkMoney("200",report.v130.result19)
            checkMoney((index * 200).toString(),report.v130.previous05Automatic)
            checkMoney("210",report.v303.result71)
        }
    }
    @Test fun checkQuarterlyVatCannotBeCarriedAsAnnual(): Unit {
        val sales: List<Income> = listOf(sale(),sale(4,500.0))
        val report: QuarterFiscalSummary = calculate(sales, inputs = FiscalManualInputs(2026,2))
        checkMoney("105",report.v303.outputQuota)
        checkMoney("1500",report.v130.income01)
        checkMoney("100",report.v130.result19)
    }
    @Test fun checkExplicitZeroPaymentIsDifferentFromAutomatic(): Unit {
        val sales: List<Income> = listOf(sale(),sale(4))
        val manual: FiscalManualInputs = FiscalManualInputs(2026,2,previous130Payments = BigDecimal.ZERO)
        checkMoney("400",calculate(sales, inputs = manual).v130.result19)
        checkMoney("200",calculate(sales, inputs = manual.copy(previous130Payments = null)).v130.result19)
    }
    @get:Rule val folder: TemporaryFolder = TemporaryFolder()
    private fun ledger(vararg invoices: Invoice): LedgerResult {
        val context: Context = mockk(relaxed = true) {
            every { cacheDir } returns folder.root
            every { getString(any()) } returns "Field"
        }
        val repo: BackupDataRepository = mockk {
            coEvery { financialSnapshot() } returns BackupDataset(
                invoices.toList(), emptyList(), emptyList(), emptyList(), emptyList()
            )
        }
        val prefs: CurrencyPreference = mockk { every { defaultCurrency } returns MutableStateFlow("EUR") }
        val rates: ExchangeRateProvider = mockk(relaxed = true)
        return runBlocking { FinancialReportWriter(context,repo,prefs,rates).generateLedger {} }
    }
    @Test fun checkLedgerPrivateExpense(): Unit {
        val personal: Invoice = expense().copy(id = 2L, activityScope = FiscalActivity.PERSONAL, proveedor = "PrivateOnly")
        val result: LedgerResult = ledger(expense().copy(id = 1L),personal)
        assertEquals(false, result.file.readText().contains("PrivateOnly"))
    }
    @Test fun checkLedgerSupplierId(): Unit {
        val result: LedgerResult = ledger(expense().copy(nifEmisor = "QA-VENDOR-ID"))
        assertEquals(true, result.file.readText().contains("QA-VENDOR-ID"))
    }
    @Test fun checkLedgerPayment(): Unit {
        val result: LedgerResult = ledger(expense().copy(irpfPercent = 15.0,total = 106.0))
        assertEquals(1,result.stats.includedInvoices)
        assertEquals("106,00",result.file.readLines().last().split(';')[5].trim('"'))
    }
    @Test fun checkIssuedInvoiceNumber(): Unit {
        val record: Income = sale().copy(evidence = DocumentEvidence(ScannedDocument(
            kind = "factura_emitida", number = "QA-SERIES-0001", recipientTaxId = "QA-CUSTOMER-ID"
        )))
        val row: List<Any> = SheetsSchema.incomeRow(record, conversion, profile)
        assertEquals(true,row.contains("QA-CUSTOMER-ID"))
        assertEquals(true,row.contains("QA-SERIES-0001"))
    }
    @Test fun checkNegativeCarryLimit(): Unit {
        val report: Fiscal130 = calculate(listOf(sale(4)),inputs = FiscalManualInputs(
            2026,2,prior130NegativeBalance = BigDecimal("300")
        )).v130
        checkMoney("200",report.previousNegatives15)
        checkMoney("0",report.result19)
    }
}
