package com.gastos.feature.backup

import com.gastos.domain.model.DocumentEvidence
import com.gastos.domain.model.DocumentTax
import com.gastos.domain.model.FiscalActivity
import com.gastos.domain.model.Income
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceDocumentKind
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.ScannedDocument
import com.gastos.domain.model.TaxEffect
import com.gastos.domain.model.TaxTreatment
import com.gastos.domain.model.VatDeductible
import com.gastos.domain.model.WithholdingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.Calendar
import java.util.TimeZone

class SpanishFiscalEngineTest {
    private val madrid = TimeZone.getTimeZone("Europe/Madrid")
    private fun date(year: Int, month: Int, day: Int): Long = Calendar.getInstance(madrid).apply {
        clear()
        set(year, month - 1, day, 12, 0, 0)
    }.timeInMillis

    private fun tax(rate: Double, base: Double, amount: Double) =
        DocumentTax("IVA", rate, base, amount, TaxTreatment.TAXABLE, TaxEffect.CHARGE)

    private fun income(
        month: Int,
        base: Double,
        rate: Double,
        quota: Double,
        withholding: Double = 0.0,
        activity: FiscalActivity = FiscalActivity.BUSINESS,
        treatment: TaxTreatment = TaxTreatment.TAXABLE
    ) = Income(
        fecha = date(2026, month, 15),
        concepto = "Ingreso",
        monto = base + quota - withholding,
        activityScope = activity,
        vatTreatment = treatment,
        withholdingState = if (withholding > 0.0) WithholdingState.KNOWN else WithholdingState.UNKNOWN,
        taxes = if (treatment == TaxTreatment.EXEMPT) emptyList() else listOf(tax(rate, base, quota)),
        evidence = DocumentEvidence(ScannedDocument(taxBase = base, vatAmount = quota,
            withholdingAmount = withholding.takeIf { it > 0.0 }))
    )

    private fun expense(
        base: Double,
        vat: Double,
        deductible: VatDeductible = VatDeductible.YES,
        activity: FiscalActivity = FiscalActivity.BUSINESS
    ) = Invoice(
        fecha = date(2026, 1, 20), proveedor = "Proveedor", tipo = InvoiceType.GASTO,
        total = base + vat, baseImponible = base, cuotaIva = vat, ivaPercent = 21.0,
        activityScope = activity, vatTreatment = TaxTreatment.TAXABLE, vatDeductible = deductible,
        documentKind = InvoiceDocumentKind.COMPLETA,
        taxes = listOf(tax(21.0, base, vat))
    )

    private fun money(value: String) = BigDecimal(value).setScale(2)

    @Test
    fun `303 keeps rates exempt and compensation separate`() {
        val incomes = listOf(
            income(1, 1_000.0, 21.0, 210.0),
            income(1, 500.0, 10.0, 50.0),
            income(1, 250.0, 4.0, 10.0),
            income(1, 100.0, 0.0, 0.0, treatment = TaxTreatment.ZERO_RATED),
            income(1, 200.0, 0.0, 0.0, treatment = TaxTreatment.EXEMPT)
        )
        val result = SpanishFiscalEngine.calculate(2026, 1, listOf(expense(300.0, 63.0)), incomes,
            FiscalManualInputs(2026, 1, vatCompensation = money("50")))
        assertEquals(money("1000.00"), result.v303.lines[0].base)
        assertEquals(money("210.00"), result.v303.lines[0].quota)
        assertEquals(money("500.00"), result.v303.lines[1].base)
        assertEquals(money("50.00"), result.v303.lines[1].quota)
        assertEquals(money("250.00"), result.v303.lines[2].base)
        assertEquals(money("10.00"), result.v303.lines[2].quota)
        assertEquals(money("100.00"), result.v303.lines[3].base)
        assertEquals(money("270.00"), result.v303.outputQuota)
        assertEquals(money("200.00"), result.v303.exemptBase)
        assertEquals(money("63.00"), result.v303.inputTotal)
        assertEquals(money("207.00"), result.v303.result46)
        assertEquals(money("50.00"), result.v303.applied78)
        assertEquals(money("157.00"), result.v303.result69)
        assertEquals(money("100.00"), result.v303.boxes["150"])
        assertEquals(money("0.00"), result.v303.boxes["151"])
        assertEquals(money("0.00"), result.v303.boxes["152"])
        assertEquals(money("270.00"), result.v303.boxes["27"])
        assertFalse(result.v303.boxes.keys.any { it in setOf("60", "61", "62", "63") })
    }

    @Test
    fun `130 is cumulative and uses only business activity`() {
        val incomes = listOf(
            income(1, 10_000.0, 0.0, 0.0, withholding = 1_000.0),
            income(2, 5_000.0, 0.0, 0.0, activity = FiscalActivity.PERSONAL)
        )
        val result = SpanishFiscalEngine.calculate(
            2026, 2, listOf(expense(1_900.0, 100.0, VatDeductible.NO)), incomes,
            FiscalManualInputs(2026, 2, previous130Payments = money("500"))
        )
        assertEquals(money("10000.00"), result.v130.income01)
        assertEquals(money("2000.00"), result.v130.expenses02)
        assertEquals(money("8000.00"), result.v130.net03)
        assertEquals(money("1600.00"), result.v130.rate20_04)
        assertEquals(money("500.00"), result.v130.previous05)
        assertEquals(money("1000.00"), result.v130.withholdings06)
        assertEquals(money("100.00"), result.v130.result07)
    }

    @Test
    fun `130 reports unclassified business records instead of silently including them`() {
        val result = SpanishFiscalEngine.calculate(
            2026, 1, emptyList(),
            listOf(income(1, 500.0, 0.0, 0.0, activity = FiscalActivity.UNKNOWN))
        )
        assertTrue(result.v130.unclassified > 0)
        assertEquals(ZERO_MONEY, result.v130.income01)
    }

    @Test
    fun `non deductible expense stays out of 303 input and inside 130`() {
        val result = SpanishFiscalEngine.calculate(
            2026, 1,
            listOf(expense(300.0, 63.0, VatDeductible.YES), expense(100.0, 21.0, VatDeductible.NO)),
            listOf(income(1, 1_000.0, 21.0, 210.0))
        )
        assertEquals(money("63.00"), result.v303.inputTotal)
        assertEquals(money("147.00"), result.v303.result46)
        assertEquals(money("1000.00"), result.v130.income01)
        assertEquals(money("421.00"), result.v130.expenses02)
    }

    @Test
    fun `303 does not duplicate a legacy income and its emitted invoice`() {
        val uuid = "legacy-income-same"
        val legacyInvoice = Invoice(
            id = 10, documentUuid = uuid, fecha = date(2026, 1, 15), proveedor = "Cliente",
            tipo = InvoiceType.INGRESO, total = 1_210.0, baseImponible = 1_000.0, cuotaIva = 210.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
            taxes = listOf(tax(21.0, 1_000.0, 210.0))
        )
        val legacyIncome = Income(
            id = 10, documentUuid = uuid, fecha = date(2026, 1, 15), concepto = "Cliente", monto = 1_210.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
            taxes = listOf(tax(21.0, 1_000.0, 210.0))
        )
        val result = SpanishFiscalEngine.calculate(2026, 1, listOf(legacyInvoice), listOf(legacyIncome))
        assertEquals(money("210.00"), result.v303.outputQuota)
        assertEquals(money("210.00"), result.v303.result46)
    }

    @Test
    fun `130 derives non deductible VAT from base and rate without quota`() {
        val invoice = expense(100.0, 21.0, VatDeductible.NO).copy(cuotaIva = null, taxes = emptyList())
        val result = SpanishFiscalEngine.calculate(2026, 1, listOf(invoice), emptyList())
        assertEquals(money("121.00"), result.v130.expenses02)
    }

    @Test
    fun `130 keeps a zero rated income without evidence at its amount`() {
        val zero = Income(
            fecha = date(2026, 1, 15), concepto = "Cero", monto = 100.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.ZERO_RATED,
            taxes = emptyList(), evidence = null
        )
        val result = SpanishFiscalEngine.calculate(2026, 1, emptyList(), listOf(zero))
        assertEquals(money("100.00"), result.v130.income01)
    }

    @Test
    fun `engine always uses EUR and Madrid period`() {
        val foreign = income(1, 500.0, 21.0, 105.0).copy(moneda = "USD")
        val result = SpanishFiscalEngine.calculate(2026, 1, emptyList(), listOf(foreign))
        assertEquals("EUR", result.currency)
        assertEquals(money("0.00"), result.v303.outputQuota)
        assertEquals(VatPeriodCalculator.quarter(2026, 1, madrid).startInclusive, result.period.startInclusive)
    }
}
