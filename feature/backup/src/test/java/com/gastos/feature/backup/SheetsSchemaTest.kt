package com.gastos.feature.backup

import com.gastos.domain.model.DocumentTax
import com.gastos.domain.model.DocumentTaxCodec
import com.gastos.domain.model.TaxTreatment
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.Product
import com.gastos.domain.model.Income
import com.gastos.repository.ExchangeRateProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.flow.MutableStateFlow

class SheetsSchemaTest {
    private val exchangeRateProvider = object : ExchangeRateProvider {
        override val rates = MutableStateFlow(mapOf("USD" to 1.0, "EUR" to 0.9, "VES" to 36.0))
        override val lastUpdated = MutableStateFlow(1_700_000_000_000L)
        override suspend fun refresh() = Unit
        override fun convert(amount: Double, from: String, to: String): Double? =
            convertWithMeta(amount, from, to)?.amount
    }

    private fun snapshot(target: String = "EUR") =
        SheetsSchema.ConversionSnapshot(targetCurrency = target, exchangeRateProvider = exchangeRateProvider)

    @Test fun `tax export has no fictitious global rate and one payable total`() {
        val taxes = listOf(DocumentTax("GST", 5.0, 100.0, 5.0, TaxTreatment.TAXABLE), DocumentTax("PST", 7.0, 100.0, 7.0, TaxTreatment.TAXABLE))
        val invoice = Invoice(fecha = 1, proveedor = "Synthetic", tipo = InvoiceType.GASTO, total = 112.0,
            baseImponible = 100.0, cuotaIva = 12.0, ivaPercent = null, taxes = taxes)
        val row = SheetsSchema.expenseRow(invoice, snapshot())
        assertEquals("", row[6])
        assertEquals(100.0, row[5])
        assertEquals(112.0, row[10])
        assertEquals(taxes, DocumentTaxCodec.decode(row[21].toString()))
        val unknown = SheetsSchema.productRow(Product(invoiceId = 1, descripcion = "Unknown", precioUnitario = 100.0,
            ivaPercent = null, ivaAmount = null, pricesIncludeTax = false), "Synthetic", "EUR", snapshot())
        assertEquals("", unknown[5])
        assertEquals("", unknown[11])
        assertEquals("Impuesto no identificado", unknown[15])
    }

    @Test
    fun `expense row matches headers and keeps id before Drive link`() {
        val row = SheetsSchema.expenseRow(
            Invoice(
                id = 9,
                documentUuid = "document-nine",
                fecha = 1L,
                proveedor = "Proveedor",
                tipo = InvoiceType.GASTO,
                categoria = "Alimentación",
                total = 121.0,
                numeroFactura = "F-9",
                baseImponible = 100.0,
                cuotaIva = 21.0,
                driveWebViewLink = "https://drive.test/9"
            ),
            snapshot()
        )

        assertEquals(SheetsSchema.recibidasHeaders.size, row.size)
        assertEquals("F-9", row[0])
        assertEquals(100.0, row[5])
        assertEquals(21.0, row[7])
        assertEquals("Alimentación", row[12])
        assertEquals("document-nine", row[14])
        assertEquals("https://drive.test/9", row[15])
        assertEquals("EUR", row[11])
    }

    @Test
    fun `product row stores invoice and product ids`() {
        val row = SheetsSchema.productRow(
            Product(
                id = 17,
                invoiceId = 9,
                descripcion = "Producto",
                precioUnitario = 10.0
            ),
            "Proveedor",
            "EUR",
            snapshot(), documentUuid = "parent-uuid"
        )

        assertEquals(SheetsSchema.productosHeaders.size, row.size)
        assertEquals("parent-uuid", row[7])
        assertEquals("parent-uuid:product:17", row[8])
        assertEquals(10.0, row[5])
        assertEquals(10.0, row[11])
    }

    @Test
    fun `missing rate leaves converted cells blank and preserves originals`() {
        val row = SheetsSchema.expenseRow(
            Invoice(
                id = 11,
                fecha = 1L,
                proveedor = "Proveedor",
                tipo = InvoiceType.GASTO,
                moneda = "ARS",
                total = 250.0
            ),
            snapshot()
        )

        assertEquals("", row[5])
        assertEquals("", row[7])
        assertEquals("", row[10])
        assertEquals(250.0, row[16])
        assertEquals("ARS", row[17])
        assertEquals("Tasa pendiente", row[20])
    }

    @Test
    fun `income row preserves original values after conversion`() {
        val row = SheetsSchema.incomeRow(
            com.gastos.domain.model.Income(
                id = 3,
                fecha = 1L,
                concepto = "Nómina",
                monto = 400.0,
                totalDevengado = 500.0,
                totalNeto = 400.0,
                moneda = "USD"
            ),
            snapshot()
        )

        assertEquals(SheetsSchema.ingresosHeaders.size, row.size)
        assertEquals("EUR", row[6])
        assertEquals("Sin categoría", row[8])
        assertEquals(400.0, row[11])
        assertEquals(500.0, row[12])
        assertEquals(400.0, row[13])
        assertTrue(row[15] is Double)
    }

    @Test
    fun `generic and payroll incomes share one row shape`() {
        val fees = Income(
            fecha = 1L,
            concepto = "Proyecto",
            monto = 1_000.0,
            categoria = "Honorarios"
        )

        val row = SheetsSchema.incomeRow(fees, snapshot())
        assertEquals(SheetsSchema.ingresosHeaders.size, row.size)
        assertEquals("Proyecto", row[0])
        assertEquals("", row[3])
        assertEquals("", row[4])
        assertEquals("Honorarios", row[8])
        assertEquals("", row[12])
        assertEquals("", row[13])
    }

    @Test
    fun `schema v11 retains column positions while replacing local ids with UUIDs`() {
        assertEquals(11, SheetsSchema.SCHEMA_VERSION)
        assertEquals("K", SheetsSchema.INGRESOS_KEY_COLUMN)
        assertEquals("AB", SheetsSchema.INGRESOS_LAST_COLUMN)
        assertEquals("UUID", SheetsSchema.ingresosHeaders[10])
    }

    @Test
    fun `summary includes converted incomes and expenses`() {
        val conversion = snapshot()
        val totals = SheetsSchema.summaryTotals(
            invoices = listOf(
                Invoice(
                    id = 1,
                    fecha = 1L,
                    proveedor = "Gasto VES",
                    tipo = InvoiceType.GASTO,
                    moneda = "VES",
                    total = 36_000.0
                )
            ),
            incomes = listOf(
                Income(
                    id = 1,
                    fecha = 1L,
                    concepto = "Ingreso EUR",
                    monto = 2_500.0,
                    moneda = "EUR"
                ),
                Income(
                    id = 2,
                    fecha = 1L,
                    concepto = "Ingreso VES",
                    monto = 200_000.0,
                    moneda = "VES"
                )
            ),
            conversion = conversion
        )

        assertEquals(900.0, totals.totalExpenses!!, 0.001)
        assertEquals(7_500.0, totals.totalIncomes!!, 0.001)
        assertEquals(6_600.0, totals.balance!!, 0.001)
        assertEquals(0, totals.pendingConversions)
        val rows = SheetsSchema.summaryRows(SheetsSchema.es, "2026-07-24", "EUR", totals)
        assertEquals("Total Ingresos", rows[4][0])
        assertEquals(7_500.0, rows[4][1])
    }

    @Test
    fun `summary excludes missing rates and counts pending conversions`() {
        val totals = SheetsSchema.summaryTotals(
            invoices = emptyList(),
            incomes = listOf(
                Income(
                    id = 3,
                    fecha = 1L,
                    concepto = "Ingreso sin tasa",
                    monto = 500.0,
                    moneda = "ARS"
                )
            ),
            conversion = snapshot()
        )

        org.junit.Assert.assertNull(totals.totalIncomes)
        org.junit.Assert.assertNull(totals.balance)
        assertEquals(1, totals.pendingConversions)
    }

    @Test
    fun `descriptor changes titles and labels by locale`() {
        val es = SheetsSchema.descriptor(SheetsSchema.LocaleCode.ES)
        val en = SheetsSchema.descriptor(SheetsSchema.LocaleCode.EN)

        assertEquals("Facturas Recibidas", es.recibidasTitle)
        assertEquals("Received Invoices", en.recibidasTitle)
        assertEquals("Resumen Financiero", es.summaryTitle)
        assertEquals("Financial Summary", en.summaryTitle)
        assertEquals("Tasa pendiente", es.conversionPendingLabel)
        assertEquals("pending rate", en.conversionPendingLabel)
    }

    @Test
    fun `detect locale prefers metadata then sheet content then fallback es`() {
        assertEquals(
            SheetsSchema.LocaleCode.EN,
            SheetsSchema.detectLocale(mapOf("finaiSchemaLocale" to "en"), listOf("Facturas Recibidas"), listOf("Nº Factura"))
        )
        assertEquals(
            SheetsSchema.LocaleCode.EN,
            SheetsSchema.detectLocale(null, listOf("Received Invoices", "Summary"), listOf("Invoice No."))
        )
        assertEquals(
            SheetsSchema.LocaleCode.ES,
            SheetsSchema.detectLocale(null, emptyList(), emptyList())
        )
    }

    @Test
    fun `summary rows follow descriptor locale`() {
        val totals = SheetsSchema.SummaryTotals(1.0, 2.0, 1.0, 0)
        val rows = SheetsSchema.summaryRows(SheetsSchema.en, "2026-07-24", "EUR", totals)
        assertEquals("Financial Summary", rows[0][0])
        assertEquals("Total income", rows[4][0])
    }

    @Test
    fun `fiscal dates use Madrid instead of the device time zone`() {
        val previous = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles"))
            val timestamp = java.time.Instant.parse("2026-04-30T23:30:00Z").toEpochMilli()
            assertEquals(4, SheetsSchema.month(timestamp))
            assertEquals(5, SheetsSchema.month(timestamp, fiscal = true))
            val invoice = Invoice(fecha = timestamp, proveedor = "Synthetic", tipo = InvoiceType.GASTO,
                total = 100.0, baseImponible = 100.0, ivaPercent = 0.0, vatTreatment = TaxTreatment.EXEMPT)
            val fiscalRow = SheetsSchema.expenseRow(invoice, snapshot(), SheetsFiscalProfile.ES_AUTONOMO)
            val genericRow = SheetsSchema.expenseRow(invoice, snapshot())
            assertEquals(5, fiscalRow[22])
            assertEquals(4, genericRow[22])
            assertEquals(java.time.LocalDate.of(2026, 5, 1).toEpochDay().toDouble() + 25569.0, fiscalRow[1])
        } finally {
            java.util.TimeZone.setDefault(previous)
        }
    }
}
