package com.gastos.feature.backup

import com.gastos.domain.model.*
import com.gastos.repository.ExchangeRateProvider
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetsFiscalProfileTest {
    private val conversion = SheetsSchema.ConversionSnapshot("EUR", SheetsSchema.LocaleCode.ES, object : ExchangeRateProvider {
        override val rates = MutableStateFlow(mapOf("EUR" to 1.0))
        override val lastUpdated = MutableStateFlow<Long?>(null)
        override suspend fun refresh() = Unit
        override fun convert(amount: Double, from: String, to: String): Double? =
            if (from.equals(to, ignoreCase = true)) amount else null
    })
    private val invoice = Invoice(
        fecha = 1_700_000_000_000, proveedor = "Proveedor", tipo = InvoiceType.GASTO,
        total = 1_060.0, baseImponible = 1_000.0, cuotaIva = 210.0, ivaPercent = 21.0, irpfPercent = 15.0,
        nifEmisor = "B00000000", nifReceptor = "B12345678",
        activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
        withholdingState = WithholdingState.KNOWN, vatDeductible = VatDeductible.YES,
        taxes = listOf(
            DocumentTax("IVA", 21.0, 1_000.0, 210.0, TaxTreatment.TAXABLE, TaxEffect.CHARGE),
            DocumentTax("IRPF", 15.0, 1_000.0, 150.0, TaxTreatment.TAXABLE, TaxEffect.WITHHOLDING)
        )
    )
    private val income = Income(
        fecha = 1_700_000_000_000, concepto = "Cliente", monto = 1_060.0,
        totalDevengado = 1_210.0, totalNeto = 1_060.0, ivaPercent = 21.0, irpfPercent = 15.0,
        activityScope = FiscalActivity.BUSINESS, vatTreatment = TaxTreatment.TAXABLE,
        withholdingState = WithholdingState.KNOWN,
        evidence = DocumentEvidence(ScannedDocument(kind = "factura_emitida", recipientTaxId = "B12345678")),
        taxes = invoice.taxes
    )

    @Test fun `ES profile appends exactly the agreed income columns`() {
        val headers = SheetsSchema.ingresosHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(listOf("Base imponible", "IVA %", "Cuota IVA", "Retención IRPF (€)", "NIF cliente"), headers.takeLast(5))
        assertEquals("Importe cobrado", headers[2])
        assertEquals(33, headers.size)
        val generic = SheetsSchema.ingresosHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC)
        assertEquals(28, generic.size)
    }

    @Test fun `ES profile appends exactly the agreed received-invoice columns`() {
        val headers = SheetsSchema.recibidasHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(listOf("Retención IRPF (€)", "Actividad o personal", "IVA deducible (sí/no)", "Trimestre"), headers.takeLast(4))
        assertEquals("Total del documento (a pagar)", headers[10])
        assertEquals(34, headers.size)
        assertEquals(30, SheetsSchema.recibidasHeaders(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.GENERIC).size)
    }

    @Test fun `ES invoice row separates base quota and withholding`() {
        val row = SheetsSchema.expenseRow(invoice, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(1_000.0, row[5])
        assertEquals(21.0, row[6])
        assertEquals(210.0, row[7])
        assertEquals(15.0, row[9])
        assertEquals(150.0, row[30])
        assertEquals("Actividad", row[31])
        assertEquals("Sí", row[32])
    }

    @Test fun `ES income row uses recipient tax id and never issuer tax id`() {
        val row = SheetsSchema.incomeRow(income, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(1_000.0, row[28])
        assertEquals(21.0, row[29])
        assertEquals(210.0, row[30])
        assertEquals(150.0, row[31])
        assertEquals("B12345678", row[32])
    }

    @Test fun `payroll and legacy issuer-only income leave customer NIF empty`() {
        val payroll = income.copy(evidence = DocumentEvidence(ScannedDocument(kind = "nomina", issuerTaxId = "B00000000", recipientTaxId = "B12345678")))
        assertEquals("", SheetsSchema.incomeRow(payroll, conversion, SheetsFiscalProfile.ES_AUTONOMO)[32])
        val legacy = income.copy(evidence = DocumentEvidence(ScannedDocument(kind = "factura_emitida", issuerTaxId = "B00000000")))
        assertEquals("", SheetsSchema.incomeRow(legacy, conversion, SheetsFiscalProfile.ES_AUTONOMO)[32])
    }

    @Test fun `unknown treatment writes blanks instead of 21 or zero withholding`() {
        val unknown = invoice.copy(vatTreatment = TaxTreatment.UNKNOWN, withholdingState = WithholdingState.UNKNOWN, taxes = emptyList())
        val row = SheetsSchema.expenseRow(unknown, conversion, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals("", row[5])
        assertEquals("", row[6])
        assertEquals("", row[7])
        assertEquals("", row[9])
        assertEquals("", row[28])
    }

    @Test fun `GENERIC row keeps the current shape and values`() {
        val row = SheetsSchema.expenseRow(invoice, conversion)
        assertEquals(30, row.size)
        assertEquals(1_000.0, row[5])
        assertEquals(21.0, row[6])
        assertEquals(210.0, row[7])
        assertTrue(row[8] == "")
    }

    @Test fun `phase A canonical header renames the old alias in place`() {
        val definition = ManagedSheet("Ingresos", listOf("Importe cobrado", "UUID"), 0)
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1, "Ingresos", listOf(listOf("Importe", "UUID"))))
        assertEquals(listOf(0, 1), plan.columns)
        plan.put(1, 0, 10.0)
        val header = plan.finish().mapNotNull { it.updateCells }.first { it.start.rowIndex == 0 }
            .rows.single().getValues()[0].userEnteredValue.stringValue
        assertEquals("Importe cobrado", header)
    }

    @Test fun `phase A total header renames the legacy total in place`() {
        val definition = ManagedSheet("Recibidas", listOf("Total del documento (a pagar)", "UUID"), 1)
        val plan = SheetsWorkbookPlan(definition, SheetSnapshot(1, "Recibidas", listOf(listOf("Total del documento", "UUID"))))
        assertEquals(listOf(0, 1), plan.columns)
        val header = plan.finish().mapNotNull { it.updateCells }.first { it.start.rowIndex == 0 }
            .rows.single().getValues()[0].userEnteredValue.stringValue
        assertEquals("Total del documento (a pagar)", header)
    }

    @Test fun `fiscal profile headers are not added to generic definitions`() {
        val generic = managedSheetDefinitions(SheetsSchema.LocaleCode.ES)
        val fiscal = managedSheetDefinitions(SheetsSchema.LocaleCode.ES, SheetsFiscalProfile.ES_AUTONOMO)
        assertEquals(28, generic[1].headers.size)
        assertEquals(33, fiscal[1].headers.size)
        assertEquals("yyyy-mm-dd", generic[1].datePattern)
        assertEquals("dd/MM/yyyy", fiscal[1].datePattern)
    }
}
