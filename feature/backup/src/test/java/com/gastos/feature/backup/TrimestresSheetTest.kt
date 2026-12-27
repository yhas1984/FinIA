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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.Calendar
import java.util.TimeZone

class TrimestresSheetTest {
    private val madrid = TimeZone.getTimeZone("Europe/Madrid")
    private fun date(month: Int) = Calendar.getInstance(madrid).apply {
        clear(); set(2026, month - 1, 15, 12, 0, 0)
    }.timeInMillis
    private fun tax(rate: Double, base: Double, amount: Double) =
        DocumentTax("IVA", rate, base, amount, TaxTreatment.TAXABLE, TaxEffect.CHARGE)

    private val income = Income(
        fecha = date(1), concepto = "Cliente", monto = 10_000.0,
        activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
        taxes = listOf(tax(21.0, 10_000.0, 2_100.0)),
        evidence = DocumentEvidence(ScannedDocument(taxBase = 10_000.0, vatAmount = 2_100.0))
    )
    private val expense = Invoice(
        fecha = date(1), proveedor = "Proveedor", tipo = InvoiceType.GASTO,
        total = 2_000.0, baseImponible = 1_900.0, cuotaIva = 100.0, ivaPercent = 5.0,
        activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
        vatDeductible = VatDeductible.NO, documentKind = InvoiceDocumentKind.COMPLETA,
        taxes = listOf(tax(5.0, 1_900.0, 100.0))
    )

    @Test fun `trimestres cells carry the same 303 and 130 figures as the engine`() {
        val summary = SpanishFiscalEngine.calculate(2026, 1, listOf(expense), listOf(income))
        val rows = TrimestresSheet.rows(summary)
        assertEquals(listOf("Bloque", "Concepto", "Importe", "Detalle"), SheetsSchema.trimestresHeaders)
        fun value(block: String, concept: String): Any? = rows.firstOrNull {
            it[0] == block && it[1] == concept
        }?.get(2)
        assertEquals(2_100.0, value("303", "IVA devengado (27)"))
        assertEquals(0.0, value("303", "IVA deducible (45)"))
        assertEquals(2_100.0, value("303", "Resultado del régimen general (46)"))
        assertEquals(10_000.0, value("130", "01 Ingresos de actividad"))
        assertEquals(2_000.0, value("130", "02 Gastos deducibles"))
        assertEquals(8_000.0, value("130", "03 Rendimiento neto"))
        assertEquals(1_600.0, value("130", "04 (20 %)"))
        assertTrue(rows.any { it[0] == "Nota" && it[2].toString().contains("No es una autoliquidación") })
        assertTrue(rows.any { it[0] == "No incluye" })
        assertTrue(NotasSheet.rows(summary).any { it[0] == "No incluye" })
        assertTrue(NotasSheet.rows(summary).any { it[0] == "Aviso" })
    }

    @Test fun `ambiguous tax bases cannot reappear through aggregated 303 or 130 fields`() {
        val taxes = listOf(tax(21.0, 100.0, 21.0), tax(10.0, 100.0, 10.0))
        val shared = expense.copy(
            total = 131.0, baseImponible = 100.0, cuotaIva = 31.0, ivaPercent = 21.0,
            vatDeductible = VatDeductible.YES, taxes = taxes
        )
        val sale = income.copy(monto = 131.0, taxes = taxes, evidence = null)
        val summary = SpanishFiscalEngine.calculate(2026, 1, listOf(shared), listOf(sale))
        assertEquals(0, summary.v303.inputTotal.signum())
        assertEquals(0, summary.v303.outputQuota.signum())
        assertEquals(0, summary.v130.expenses02.signum())
        assertEquals(0, summary.v130.income01.signum())
        assertTrue(NotasSheet.rows(summary).any { it[1].toString().contains("bases de impuestos ambiguas (2)") })
    }

    @Test fun `notes omit payments for a disabled model and include the setup warning`() {
        val summary = SpanishFiscalEngine.calculate(2026, 1, listOf(expense), listOf(income))
            .copy(supports130 = false, setupWarning = "Revisar configuración")
        val rows = NotasSheet.rows(summary)
        assertTrue(rows.none { it.first().toString().contains("130") })
        assertTrue(rows.contains(listOf("Aviso", "Revisar configuración")))
    }

    @Test fun `trimestres 130 uses accumulated business data and manual payments`() {
        val summary = SpanishFiscalEngine.calculate(
            2026, 2, listOf(expense), listOf(income),
            FiscalManualInputs(2026, 2, previous130Payments = BigDecimal("500.00"))
        )
        val rows = TrimestresSheet.rows(summary)
        val result = rows.first { it[0] == "130" && it[1] == "07 Resultado previo" }[2]
        assertEquals(1_100.0, result)
    }
}
