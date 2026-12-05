package com.gastos.feature.backup

import com.gastos.domain.model.DocumentEvidence
import com.gastos.domain.model.DocumentTax
import com.gastos.domain.model.FiscalActivity
import com.gastos.domain.model.Income
import com.gastos.domain.model.Invoice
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

class QuarterFiscalParityTest {
    private val madrid = TimeZone.getTimeZone("Europe/Madrid")
    private fun date() = Calendar.getInstance(madrid).apply {
        clear(); set(2026, 0, 15, 12, 0, 0)
    }.timeInMillis
    private fun tax(rate: Double, base: Double, amount: Double) =
        DocumentTax("IVA", rate, base, amount, TaxTreatment.TAXABLE, TaxEffect.CHARGE)

    @Test fun `app csv pdf text and sheet read the same quarter figures`() {
        val income = Income(
            fecha = date(), concepto = "Cliente", monto = 12_100.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
            taxes = listOf(tax(21.0, 10_000.0, 2_100.0)),
            evidence = DocumentEvidence(ScannedDocument(taxBase = 10_000.0, vatAmount = 2_100.0))
        )
        val expense = Invoice(
            fecha = date(), proveedor = "Proveedor", tipo = InvoiceType.GASTO,
            total = 2_000.0, baseImponible = 1_900.0, cuotaIva = 100.0, ivaPercent = 5.0,
            activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
            vatDeductible = VatDeductible.NO,
            taxes = listOf(tax(5.0, 1_900.0, 100.0))
        )
        val quarter = SpanishFiscalEngine.calculate(2026, 1, listOf(expense), listOf(income))
        val labels = FiscalSummaryLabels(
            title = "Resumen", period = "Periodo", country = "País", currency = "Moneda",
            outputBlock = "Repercutido", inputBlock = "Soportado", rate = "Tipo", base = "Base",
            quota = "Cuota", documents = "Documentos", outputTotal = "Total repercutido",
            inputTotal = "Total soportado", result = "Diferencia", resultToPay = "A ingresar",
            resultToOffset = "A compensar", resultZero = "Sin cuota", resultZeroWithExcluded = "Resultado",
            irpfWithheld = "IRPF retenido", irpfPaid = "IRPF soportado", excludedTitle = "Excluidos",
            excludedForeignCurrency = "Otra moneda", excludedMissingTaxData = "Sin IVA",
            excludedMissingRate = "Sin tipo", excludedExempt = "Exento", disclaimer = "Aviso",
            deadline = "Plazo", empty = "Vacío"
        )
        val fiscal = VatSummaryCalculator.summary(
            quarter.period, "EUR", listOf(expense), listOf(income)
        ).copy(quarter = quarter)
        val csv = FiscalSummaryText.csvRows(fiscal, labels)
        val text = FiscalSummaryText.lines(fiscal, labels)
        val sheet = TrimestresSheet.rows(quarter)

        fun csvValue(key: String): String? = csv.firstOrNull { it.firstOrNull() == key }?.getOrNull(2)
        fun sheetValue(block: String, concept: String): Any? =
            sheet.firstOrNull { it[0] == block && it[1] == concept }?.getOrNull(2)

        assertEquals(quarter.v303.result46.toPlainString(), csvValue("303 casilla 46"))
        assertEquals(quarter.v303.result46.toDouble(), sheetValue("303", "Resultado del régimen general (46)"))
        assertEquals(quarter.v130.result07.toPlainString(), csvValue("130 07 resultado"))
        assertEquals(quarter.v130.result07.toDouble(), sheetValue("130", "07 Resultado previo"))
        assertTrue(text.any { it.contains("303 estimado") })
        assertTrue(text.any { it.contains("130 estimado") })
        assertTrue(text.any { it.contains("Resultado 69") })
        assertEquals(BigDecimal("2100.00"), quarter.v303.result46)
    }
}
