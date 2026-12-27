package com.gastos.feature.backup

import com.gastos.domain.model.DocumentEvidence
import com.gastos.domain.model.DocumentTax
import com.gastos.domain.model.FiscalActivity
import com.gastos.domain.model.FiscalActivityType
import com.gastos.domain.model.FiscalContributorType
import com.gastos.domain.model.FiscalTerritory
import com.gastos.domain.model.Income
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceDocumentKind
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.IrpfRegime
import com.gastos.domain.model.ScannedDocument
import com.gastos.domain.model.SpanishFiscalSetup
import com.gastos.domain.model.TaxEffect
import com.gastos.domain.model.TaxTreatment
import com.gastos.domain.model.VatDeductible
import com.gastos.domain.model.VatRegime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.Calendar
import java.util.TimeZone

/** Casos de aceptación T1–T12 del informe fiscal, ejecutados contra el motor real. */
class FiscalAcceptanceTest {
    private val madrid = TimeZone.getTimeZone("Europe/Madrid")
    private fun date(month: Int, day: Int = 15) = Calendar.getInstance(madrid).apply {
        clear(); set(2026, month - 1, day, 12, 0, 0)
    }.timeInMillis

    private fun money(value: String) = BigDecimal(value).setScale(2)

    private fun setup(
        activity: FiscalActivityType = FiscalActivityType.PROFESIONAL,
        irpf: IrpfRegime = IrpfRegime.ED_SIMPLIFICADA,
        vat: VatRegime = VatRegime.GENERAL,
        territory: FiscalTerritory = FiscalTerritory.COMUN,
        exempt70: Boolean = false,
        previousNet: Double? = null,
        operations: List<com.gastos.domain.model.SpecialOperation> = emptyList(),
        year: Int = 2026
    ) = SpanishFiscalSetup(
        country = "ES", territory = territory, indirectTerritory = territory,
        contributorType = FiscalContributorType.AUTONOMO_PF, activity = activity,
        irpfRegime = irpf, vatRegime = vat, exempt130By70 = exempt70,
        specialOperations = operations, previousYearNetIncome = previousNet,
        year = year, confirmedAt = 1L
    )

    private fun charge(rate: Double, base: Double, quota: Double) =
        DocumentTax("IVA", rate, base, quota, TaxTreatment.TAXABLE, TaxEffect.CHARGE)

    private fun withhold(rate: Double, base: Double, amount: Double) =
        DocumentTax("IRPF", rate, base, amount, TaxTreatment.TAXABLE, TaxEffect.WITHHOLDING)

    private fun sale(
        base: Double = 1_000.0,
        vatRate: Double = 21.0,
        withholdingRate: Double = 15.0,
        month: Int = 1,
        treatment: TaxTreatment = TaxTreatment.TAXABLE,
        deductible: VatDeductible = VatDeductible.YES,
        documentKind: InvoiceDocumentKind = InvoiceDocumentKind.COMPLETA,
        currency: String = "EUR",
        needsBaseReview: Boolean = false
    ): Income {
        val vat = base * vatRate / 100.0
        val ret = base * withholdingRate / 100.0
        val taxes = buildList {
            if (treatment == TaxTreatment.TAXABLE || treatment == TaxTreatment.ZERO_RATED) add(charge(vatRate, base, vat))
            if (ret > 0) add(withhold(withholdingRate, base, ret))
        }
        return Income(
            fecha = date(month), concepto = "Cliente", monto = base + vat - ret,
            ivaPercent = vatRate, irpfPercent = withholdingRate,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = treatment,
            withholdingState = com.gastos.domain.model.WithholdingState.KNOWN,
            needsBaseReview = needsBaseReview,
            evidence = DocumentEvidence(ScannedDocument(taxBase = base, vatAmount = vat,
                withholdingAmount = ret.takeIf { it > 0 }, recipientTaxId = "B12345678")),
            taxes = taxes, moneda = currency
        )
    }

    private fun purchase(
        base: Double = 4_000.0,
        vatRate: Double = 21.0,
        vatPct: Int = 100,
        irpfPct: Int = 100,
        deductible: VatDeductible = VatDeductible.YES,
        documentKind: InvoiceDocumentKind = InvoiceDocumentKind.COMPLETA,
        activity: FiscalActivity = FiscalActivity.BUSINESS,
        treatment: TaxTreatment = TaxTreatment.TAXABLE,
        month: Int = 1,
        currency: String = "EUR",
        nif: String? = "B12345678"
    ): Invoice {
        val quota = base * vatRate / 100.0
        return Invoice(
            fecha = date(month), proveedor = "Proveedor", tipo = InvoiceType.GASTO,
            total = base + quota, baseImponible = base, cuotaIva = quota, ivaPercent = vatRate,
            activityScope = activity, vatTreatment = treatment, vatDeductible = deductible,
            documentKind = documentKind, vatDeductiblePct = vatPct, irpfDeductiblePct = irpfPct,
            nifReceptor = nif, moneda = currency,
            taxes = listOf(charge(vatRate, base, quota))
        )
    }

    @Test fun `T7 303 basic uses exact boxes 07 08 09 27 45 46 64 66 69 71`() {
        val result = SpanishFiscalEngine.calculate(2026, 1, listOf(purchase()), listOf(sale(10_000.0, withholdingRate = 0.0)))
        val boxes = result.v303.boxes
        assertEquals(money("10000.00"), boxes["07"])
        assertEquals(money("21.00"), boxes["08"])
        assertEquals(money("2100.00"), boxes["09"])
        assertEquals(money("4000.00"), boxes["28"])
        assertEquals(money("840.00"), boxes["29"])
        assertEquals(money("2100.00"), boxes["27"])
        assertEquals(money("840.00"), boxes["45"])
        assertEquals(money("1260.00"), boxes["46"])
        assertEquals(money("1260.00"), boxes["64"])
        assertEquals(money("1260.00"), boxes["66"])
        assertEquals(money("1260.00"), boxes["69"])
        assertEquals(money("1260.00"), boxes["71"])
        assertFalse(boxes.keys.any { it in setOf("60", "61", "62", "63") })
        val line21 = result.v303.lines.first { it.rate.compareTo(BigDecimal("21")) == 0 }
        assertEquals("07", line21.baseBox)
        assertEquals("08", line21.rateBox)
        assertEquals("09", line21.quotaBox)
    }

    @Test fun `T8 compensation goes to 110 78 87 and result 69`() {
        val result = SpanishFiscalEngine.calculate(
            2026, 1, listOf(purchase()), listOf(sale(10_000.0, withholdingRate = 0.0)),
            FiscalManualInputs(2026, 1, vatCompensation = money("500"))
        )
        assertEquals(money("500.00"), result.v303.boxes["110"])
        assertEquals(money("500.00"), result.v303.boxes["78"])
        assertEquals(money("760.00"), result.v303.boxes["69"])
        assertEquals(money("0.00"), result.v303.boxes["87"])
    }

    @Test fun `T11 zero rated goes to 150 151 152 and not to 07 08 09`() {
        val result = SpanishFiscalEngine.calculate(
            2026, 1, emptyList(),
            listOf(sale(500.0, vatRate = 0.0, withholdingRate = 0.0, treatment = TaxTreatment.ZERO_RATED))
        )
        assertEquals(money("500.00"), result.v303.boxes["150"])
        assertEquals(money("0.00"), result.v303.boxes["151"])
        assertEquals(money("0.00"), result.v303.boxes["152"])
        assertEquals(money("0.00"), result.v303.boxes["27"])
        assertEquals(money("0.00"), result.v303.boxes["07"])
    }

    @Test fun `T10 exempt art 20 does not go to 150-152 and is not taxed`() {
        val result = SpanishFiscalEngine.calculate(
            2026, 1, emptyList(),
            listOf(sale(500.0, vatRate = 0.0, withholdingRate = 0.0, treatment = TaxTreatment.EXEMPT))
        )
        assertEquals(money("500.00"), result.v303.exemptBase)
        assertEquals(money("0.00"), result.v303.boxes["150"])
        assertEquals(money("0.00"), result.v303.boxes["27"])
        assertEquals(money("500.00"), result.v130.income01)
    }

    @Test fun `M2 exempt income without taxBase uses monto as informative base`() {
        val exempt = Income(
            fecha = date(1), concepto = "Exenta", monto = 500.0, ivaPercent = 0.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.EXEMPT,
            evidence = null
        )
        val result = SpanishFiscalEngine.calculate(2026, 1, emptyList(), listOf(exempt))
        assertEquals(money("500.00"), result.v303.exemptBase)
        assertEquals(money("500.00"), result.v130.income01)
    }

    @Test fun `T1 income 130 base and withholding do not diverge`() {
        val result = SpanishFiscalEngine.calculate(2026, 1, emptyList(), listOf(sale(1_000.0)))
        assertEquals(money("1000.00"), result.v130.income01)
        assertEquals(money("150.00"), result.v130.withholdings06)
        assertEquals(money("200.00"), result.v130.rate04)
        assertEquals(money("50.00"), result.v130.result07)
        assertEquals(money("50.00"), result.v130.result19)
    }

    @Test fun `T2 negative first quarter and prior negatives cap at 14`() {
        val q1 = SpanishFiscalEngine.calculate(
            2026, 1,
            listOf(purchase(base = 2_100.0, vatRate = 0.0, irpfPct = 100)),
            listOf(sale(1_500.0, vatRate = 0.0, withholdingRate = 0.0)),
            FiscalManualInputs(2026, 1),
            setup(previousNet = 8_000.0)
        )
        // Sin IVA en el gasto, el 130 resta 2.100; 03 = -600, 04 = 0, 06 = 0, 07 = 0.
        assertEquals(money("0.00"), q1.v130.rate04)
        assertEquals(money("0.00"), q1.v130.result07)

        val q2 = SpanishFiscalEngine.calculate(
            2026, 2,
            listOf(
                purchase(base = 2_100.0, vatRate = 0.0, irpfPct = 100),
                purchase(base = 1_900.0, vatRate = 0.0, irpfPct = 100, month = 4)
            ),
            listOf(
                sale(1_500.0, vatRate = 0.0, withholdingRate = 0.0),
                sale(5_500.0, vatRate = 0.0, withholdingRate = 0.0, month = 4)
            ),
            FiscalManualInputs(2026, 2, prior130NegativeBalance = money("100")),
            setup(previousNet = 8_000.0)
        )
        assertEquals(money("7000.00"), q2.v130.income01)
        // Difícil justificación sobre el rendimiento corriente: 5 % de (7.000 − 4.000) = 150.
        assertEquals(money("4150.00"), q2.v130.expenses02)
        assertEquals(money("2850.00"), q2.v130.net03)
        assertEquals(money("570.00"), q2.v130.rate04)
        assertEquals(money("0.00"), q2.v130.previous05)
        assertEquals(money("570.00"), q2.v130.result07)
        assertEquals(money("100.00"), q2.v130.minoracion13)
        assertEquals(money("100.00"), q2.v130.previousNegatives15)
        assertEquals(money("370.00"), q2.v130.result19)
    }

    @Test fun `T5 previous year income 9500 gives box 13 of 75`() {
        val result = SpanishFiscalEngine.calculate(
            2026, 1,
            listOf(purchase(base = 1_000.0, vatRate = 0.0, irpfPct = 100)),
            listOf(sale(1_000.0, vatRate = 0.0, withholdingRate = 0.0)),
            FiscalManualInputs(2026, 1),
            setup(previousNet = 9_500.0)
        )
        // 04 = 0 porque 03 = 0; 13 sigue siendo la minoración del año anterior.
        assertEquals(money("75.00"), result.v130.minoracion13)
        assertEquals(money("0.00"), result.v130.box12)
        assertEquals(money("-75.00"), result.v130.box14)
    }

    @Test fun `box 05 is preloaded from positive previous quarters and editable`() {
        val invoices = emptyList<Invoice>()
        val incomes = listOf(sale(1_000.0, vatRate = 0.0, withholdingRate = 0.0, month = 1))
        val q2 = SpanishFiscalEngine.calculate(
            2026, 2, invoices,
            incomes + sale(1_000.0, vatRate = 0.0, withholdingRate = 0.0, month = 4),
            FiscalManualInputs(2026, 2), setup(irpf = IrpfRegime.ED_NORMAL)
        )
        assertEquals(money("200.00"), q2.v130.previous05Automatic)
        assertEquals(money("200.00"), q2.v130.previous05)
        assertEquals(money("200.00"), q2.v130.result07)
        val overridden = SpanishFiscalEngine.calculate(
            2026, 2, invoices,
            incomes + sale(1_000.0, vatRate = 0.0, withholdingRate = 0.0, month = 4),
            FiscalManualInputs(2026, 2, previous130Payments = money("150")),
            setup(irpf = IrpfRegime.ED_NORMAL)
        )
        assertEquals(money("250.00"), overridden.v130.result07)
        val forcedZero = SpanishFiscalEngine.calculate(
            2026, 2, invoices,
            incomes + sale(1_000.0, vatRate = 0.0, withholdingRate = 0.0, month = 4),
            FiscalManualInputs(2026, 2, previous130Payments = money("0")),
            setup(irpf = IrpfRegime.ED_NORMAL)
        )
        assertEquals(money("200.00"), forcedZero.v130.previous05Automatic)
        assertEquals(money("0.00"), forcedZero.v130.previous05)
        assertEquals(money("400.00"), forcedZero.v130.result07)
    }

    @Test fun `unclassified counters include business records with unresolved classification`() {
        val expenses = listOf(
            purchase(deductible = VatDeductible.UNKNOWN),
            purchase(deductible = VatDeductible.YES, documentKind = InvoiceDocumentKind.UNKNOWN),
            purchase(treatment = TaxTreatment.UNKNOWN)
        )
        val result = SpanishFiscalEngine.calculate(
            2026, 1, expenses,
            listOf(sale(treatment = TaxTreatment.UNKNOWN))
        )
        assertEquals(3, result.v303.unclassifiedExpenses)
        assertEquals(1, result.v303.unclassifiedIncomes)
        assertTrue(result.warnings.any { it.contains("3 gastos sin clasificar") })
        assertTrue(result.warnings.any { it.contains("1 ingresos sin clasificar") })
    }

    @Test fun `T4B UNKNOWN expenses are not deducted and are reported`() {
        val unknown = purchase(activity = FiscalActivity.UNKNOWN, nif = null,
            documentKind = InvoiceDocumentKind.UNKNOWN)
        val result = SpanishFiscalEngine.calculate(
            2026, 1, listOf(unknown), listOf(sale(1_000.0, withholdingRate = 0.0))
        )
        assertEquals(money("0.00"), result.v303.inputTotal)
        assertEquals(1, result.v303.unclassifiedExpenses)
        assertTrue(result.warnings.any { it.contains("sin clasificar") })
    }

    @Test fun `T4C turismo deducts 50 percent VAT and zero IRPF`() {
        val tourism = purchase(base = 2_000.0, vatRate = 21.0, vatPct = 50, irpfPct = 0)
        val result = SpanishFiscalEngine.calculate(2026, 1, listOf(tourism), emptyList())
        assertEquals(money("210.00"), result.v303.inputTotal)
        assertEquals(money("0.00"), result.v130.expenses02)
    }

    @Test fun `T5 ticket without NIF does not deduct VAT but stays an IRPF expense`() {
        val ticket = purchase(base = 50.0, vatRate = 21.0, deductible = VatDeductible.YES,
            documentKind = InvoiceDocumentKind.TICKET, nif = null)
        val result = SpanishFiscalEngine.calculate(2026, 1, listOf(ticket), emptyList())
        assertEquals(money("0.00"), result.v303.inputTotal)
        assertEquals(money("60.50"), result.v130.expenses02)
    }

    @Test fun `T6 hard to justify uses current year income and is capped in EDS`() {
        val q4 = SpanishFiscalEngine.calculate(
            2026, 4,
            listOf(purchase(base = 0.0, vatRate = 0.0, irpfPct = 100)),
            listOf(sale(40_000.0, vatRate = 0.0, withholdingRate = 0.0)),
            FiscalManualInputs(2026, 4, hardToJustifyAdjustment = money("4000")),
            setup(previousNet = 40_000.0)
        )
        // Sin gastos, 02 = 10 % de 40.000, topado a 3.000 (el ajuste de 4.000 no se acepta solo).
        assertEquals(money("3000.00"), q4.v130.expenses02)
        val q1 = SpanishFiscalEngine.calculate(
            2026, 1,
            listOf(purchase(base = 0.0, vatRate = 0.0, irpfPct = 100)),
            listOf(sale(10_000.0, vatRate = 0.0, withholdingRate = 0.0)),
            FiscalManualInputs(2026, 1), setup(previousNet = 40_000.0)
        )
        // La base es el rendimiento corriente (10.000), no los 40.000 del año anterior: 500.
        assertEquals(money("500.00"), q1.v130.expenses02)
        assertEquals(money("10000.00"), q1.v130.income01)
    }

    @Test fun `T6b legacy adjustment cannot increase the statutory expense`() {
        val withAdjustment = SpanishFiscalEngine.calculate(
            2026, 1, emptyList(),
            listOf(sale(10_000.0, vatRate = 0.0, withholdingRate = 0.0)),
            FiscalManualInputs(2026, 1, hardToJustifyAdjustment = money("1000")),
            setup(previousNet = 40_000.0)
        )
        assertTrue(withAdjustment.warnings.any { it.contains("ajuste manual") })
        assertEquals(money("500.00"), withAdjustment.v130.expenses02)

        val negative = SpanishFiscalEngine.calculate(
            2026, 1,
            listOf(purchase(base = 2_000.0, vatRate = 0.0, irpfPct = 100)),
            listOf(sale(1_000.0, vatRate = 0.0, withholdingRate = 0.0)),
            FiscalManualInputs(2026, 1, hardToJustifyAdjustment = money("1000")),
            setup(previousNet = 40_000.0)
        )
        // Sin rendimiento corriente positivo no hay gasto de difícil justificación.
        assertEquals(money("2000.00"), negative.v130.expenses02)
    }

    @Test fun `box 13 is missing for ED normal too`() {
        val result = SpanishFiscalEngine.calculate(
            2026, 1, emptyList(),
            listOf(sale(1_000.0, vatRate = 0.0, withholdingRate = 0.0)),
            FiscalManualInputs(2026, 1), setup(irpf = IrpfRegime.ED_NORMAL)
        )
        assertTrue(result.v130.needsPreviousYearIncome)
        assertEquals(money("0.00"), result.v130.minoracion13)
        assertTrue(result.warnings.any { it.contains("rendimiento neto del año anterior") })
    }

    @Test fun `M4 foreign currency is excluded with a warning`() {
        val result = SpanishFiscalEngine.calculate(
            2026, 1, emptyList(),
            listOf(sale(1_000.0, currency = "USD"))
        )
        assertEquals(money("0.00"), result.v130.income01)
        assertTrue(result.warnings.any { it.contains("otra moneda") })
    }

    @Test fun `M3 UNKNOWN expense without base is not guessed at 21 percent`() {
        val unknown = Invoice(
            fecha = date(1), proveedor = "Dudoso", tipo = InvoiceType.GASTO, total = 121.0,
            baseImponible = null, cuotaIva = null, ivaPercent = null,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.UNKNOWN,
            vatDeductible = VatDeductible.YES, documentKind = InvoiceDocumentKind.UNKNOWN
        )
        val result = SpanishFiscalEngine.calculate(2026, 1, listOf(unknown), emptyList())
        assertEquals(money("0.00"), result.v130.expenses02)
        assertTrue(result.v130.unclassified > 0)
    }

    @Test fun `70 percent exemption keeps 303 and hides 130`() {
        val result = SpanishFiscalEngine.calculate(
            2026, 1, emptyList(), listOf(sale(1_000.0)),
            FiscalManualInputs(2026, 1), setup(exempt70 = true)
        )
        assertTrue(result.supports303)
        assertFalse(result.supports130)
        assertTrue(result.setupWarning!!.contains("solo el 303"))
    }

    @Test fun `incomes marked to review are excluded and counted`() {
        val result = SpanishFiscalEngine.calculate(
            2026, 1, emptyList(),
            listOf(sale(1_000.0, needsBaseReview = true))
        )
        assertEquals(money("0.00"), result.v130.income01)
        assertEquals(1, result.v130.toReview)
        assertTrue(result.warnings.any { it.contains("revisar base") })
    }
}

class BookQuarterTest {
    private val madrid = TimeZone.getTimeZone("Europe/Madrid")
    private fun at(year: Int, month: Int, day: Int) = Calendar.getInstance(madrid).apply {
        clear(); set(year, month - 1, day, 12, 0, 0)
    }.timeInMillis

    @Test fun `I9 current quarter comes from Madrid clock and future documents are ignored with a warning`() {
        val income = Income(
            fecha = at(2026, 2, 10), concepto = "Cliente", monto = 1_000.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
            evidence = DocumentEvidence(ScannedDocument(taxBase = 1_000.0))
        )
        val future = income.copy(fecha = at(2027, 5, 1))
        val summary = fiscalBookSummary(
            invoices = emptyList(), incomes = listOf(income, future),
            manual = null, setup = null, now = at(2026, 2, 15)
        )
        assertEquals(2026, summary.period.year)
        assertEquals(1, summary.period.quarter)
        assertEquals(BigDecimal("1000.00"), summary.v130.income01)
        assertTrue(summary.warnings.any { it.contains("fecha futura") })
    }

    @Test fun `a future movement in the same quarter enters the report only when its date arrives`() {
        val date = at(2026, 3, 10)
        val incomes = listOf(Income(
            fecha = date, concepto = "Cliente", monto = 100.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
            evidence = DocumentEvidence(ScannedDocument(taxBase = 100.0))
        ))
        fun report(now: Long) = fiscalBookSummary(emptyList(), incomes, null, null, now)
        assertEquals(0, report(date - 1).v130.income01.signum())
        assertEquals(BigDecimal("100.00"), report(date).v130.income01)
        fun clock(now: Long) = fiscalBookClockKey(emptyList(), incomes, now)
        assertFalse(clock(date - 1) == clock(date))
        assertEquals(clock(date), clock(date + 1))
        val next = VatPeriodCalculator.quarter(2026, 2, TimeZone.getTimeZone("Europe/Madrid")).startInclusive
        assertFalse(clock(next - 1) == clock(next))
    }

    @Test fun `book summary loads manual inputs for the current quarter from the provider`() {
        val income = Income(
            fecha = at(2026, 2, 10), concepto = "Cliente", monto = 1_000.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
            evidence = DocumentEvidence(ScannedDocument(taxBase = 1_000.0))
        )
        var requested: Pair<Int, Int>? = null
        val summary = fiscalBookSummary(
            invoices = emptyList(), incomes = listOf(income),
            manual = null, setup = null, now = at(2026, 2, 15),
            manualInputsFor = { year, quarter ->
                requested = year to quarter
                FiscalManualInputs(year, quarter, amortizations = BigDecimal("100.00"))
            }
        )
        assertEquals(2026 to 1, requested)
        assertEquals(BigDecimal("100.00"), summary.v130.expenses02)
    }

    @Test fun `year workbook asks for each quarter's own manual inputs`() {
        val income = Income(
            fecha = at(2026, 2, 10), concepto = "Cliente", monto = 1_000.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
            evidence = DocumentEvidence(ScannedDocument(taxBase = 1_000.0))
        )
        val summaries = fiscalYearSummaries(2026, emptyList(), listOf(income), null) { year, quarter ->
            FiscalManualInputs(year, quarter, previous130Payments = BigDecimal.valueOf(quarter * 100L))
        }
        assertEquals(listOf(1, 2, 3, 4), summaries.map { it.period.quarter })
        assertEquals(BigDecimal("0.00"), summaries[0].v130.previous05)
        assertEquals(BigDecimal("200.00"), summaries[1].v130.previous05)
        assertEquals(BigDecimal("300.00"), summaries[2].v130.previous05)
        assertEquals(BigDecimal("400.00"), summaries[3].v130.previous05)
    }

    @Test fun `selected year keeps its own closing balance when the calendar changes`() {
        val setup = SpanishFiscalSetup(country = "ES", territory = FiscalTerritory.COMUN,
            indirectTerritory = FiscalTerritory.COMUN, contributorType = FiscalContributorType.AUTONOMO_PF,
            activity = FiscalActivityType.EMPRESARIAL, irpfRegime = IrpfRegime.ED_NORMAL,
            vatRegime = VatRegime.GENERAL, year = 2026, previousYearNetIncome = 8500.0, confirmedAt = 1L)
        val now = at(2027, 2, 1)
        val closed = fiscalBookSummary(emptyList(), emptyList(), null, setup, now)
        assertEquals(2026, closed.period.year)
        assertEquals(4, closed.period.quarter)
        assertEquals(BigDecimal("100.00"), closed.v130.minoracion13)
        val next = setup.draftForYear(2027).copy(confirmedAt = 2L,
            turnover2025 = com.gastos.domain.model.ReferenceTurnover.AT_LEAST_250000).withHistoryFrom(setup)
        val open = fiscalBookSummary(emptyList(), emptyList(), null, next, now)
        assertEquals(2027, open.period.year)
        assertEquals(BigDecimal("20"), open.v130.ratePercent)
        assertTrue(open.v130.needsPreviousYearIncome)
        assertFalse(open.supports303)
        val historic = SpanishFiscalEngine.calculate(2026, 4, emptyList(), emptyList(), setup = next)
        assertEquals(closed.v130, historic.v130)
        assertTrue(historic.supports303)
        val future = fiscalBookSummary(emptyList(), emptyList(), null, next, at(2026, 12, 31))
        assertFalse(future.supports130)
        assertTrue(future.warnings.any { it.contains("aún no ha comenzado") })
    }

    @Test fun `2027 parameters note and TrimestresSheet year row reflect 2027`() {
        val setup2027 = SpanishFiscalSetup(
            country = "ES", territory = FiscalTerritory.COMUN, indirectTerritory = FiscalTerritory.COMUN,
            contributorType = FiscalContributorType.AUTONOMO_PF, activity = FiscalActivityType.PROFESIONAL,
            irpfRegime = IrpfRegime.ED_SIMPLIFICADA, vatRegime = VatRegime.GENERAL,
            year = 2027, confirmedAt = 1L
        )
        val summary2027 = SpanishFiscalEngine.calculate(2027, 1, emptyList(), emptyList(), setup = setup2027)
        assertTrue(summary2027.parametersNote!!.contains("parámetros 2027"))
        val rows = TrimestresSheet.yearRows(listOf(summary2027))
        assertEquals("Parámetros 2027", rows.first()[3])
    }
}
