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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId

class FinancialReportWriterLedgerTest {

    private val november = LocalDate.of(2026, 11, 2)
        .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun invoice(
        id: Long,
        total: Double,
        base: Double? = null,
        quota: Double? = null,
        rate: Double? = 21.0,
        taxes: List<DocumentTax> = emptyList(),
        type: InvoiceType = InvoiceType.GASTO
    ) = Invoice(
        id = id,
        fecha = november,
        proveedor = "Proveedor $id",
        tipo = type,
        activityScope = FiscalActivity.BUSINESS,
        documentKind = InvoiceDocumentKind.COMPLETA,
        vatTreatment = TaxTreatment.TAXABLE,
        vatDeductible = VatDeductible.YES,
        total = total,
        numeroFactura = "F-$id",
        baseImponible = base,
        cuotaIva = quota,
        ivaPercent = rate,
        taxes = taxes
    )

    private fun tax(rate: Double, base: Double, amount: Double) = DocumentTax(
        name = "IVA",
        rate = rate,
        base = base,
        amount = amount,
        treatment = TaxTreatment.TAXABLE,
        effect = TaxEffect.CHARGE
    )

    private fun writer(root: File, invoices: List<Invoice>): FinancialReportWriter {
        val context = mockk<Context>(relaxed = true) {
            every { cacheDir } returns root
            every { filesDir } returns root
            every { getString(any()) } answers {
                if (firstArg<Int>() == R.string.csv_header_supplier) "Proveedor" else "etiqueta"
            }
        }
        return FinancialReportWriter(
            context = context,
            repository = mockk<BackupDataRepository> {
                coEvery { financialSnapshot() } returns BackupDataset(
                    invoices = invoices,
                    products = emptyList(),
                    incomes = emptyList(),
                    fiscalConfigs = emptyList(),
                    chatMessages = emptyList()
                )
            },
            currencyPreference = mockk<CurrencyPreference> {
                every { defaultCurrency } returns MutableStateFlow("EUR")
            },
            exchangeRateProvider = mockk<ExchangeRateProvider> {
                every { rates } returns MutableStateFlow(mapOf("EUR" to 1.0))
                every { lastUpdated } returns MutableStateFlow(1L)
            }
        )
    }

    @get:org.junit.Rule val temporaryFolder = org.junit.rules.TemporaryFolder()

    private val surchargeInvoice = invoice(
        1, 126.2, 100.0, 21.0, taxes = listOf(
            tax(21.0, 100.0, 21.0), tax(5.2, 100.0, 5.2).copy(name = "Recargo")
        )
    )

    @Test fun `net amount is stable when the same withholding is itemized`() = runTest {
        val net = invoice(1, 106.0, 100.0, 21.0).copy(irpfPercent = 15.0)
        val itemized = net.copy(id = 2, taxes = listOf(
            tax(21.0, 100.0, 21.0), DocumentTax("IRPF", 15.0, 100.0, 15.0, TaxTreatment.TAXABLE, TaxEffect.WITHHOLDING)
        ))
        val ledger = writer(temporaryFolder.root, listOf(net, itemized)).generateLedger {}
        assertEquals(listOf("106,00", "106,00"), ledger.file.readLines().drop(1).map { it.split(';')[5].trim('"') })
    }

    @Test fun `one shared base appears once and the surcharge remains in the total`() = runTest {
        val ledger = writer(temporaryFolder.root, listOf(surchargeInvoice)).generateLedger {}
        val fields = ledger.file.readLines().drop(1).single().split(';')
        assertEquals("126,20", fields[5].trim('"'))
        assertEquals("100,00", fields[7].trim('"'))
        assertEquals("21,00", fields[9].trim('"'))
        assertTrue(fields[14].contains("Recargo"))
    }

    @Test fun `VAT summary does not count the surcharge as another VAT rate`() {
        val summary = VatSummaryCalculator.summary(VatPeriodCalculator.quarter(2026, 4), "EUR", listOf(surchargeInvoice), emptyList())
        assertEquals(java.math.BigDecimal("100.00"), summary.input.base)
        assertEquals(java.math.BigDecimal("21.00"), summary.input.quota)
    }

    @Test fun `independent equal bases reconcile to the cent while ambiguous overlaps need review`() = runTest {
        val taxes = listOf(tax(21.0, 100.0, 21.0), tax(10.0, 100.0, 10.0))
        val mixed = invoice(1, 200.99, 200.0, 31.0, taxes = taxes).copy(irpfPercent = 15.0)
        val overlap = invoice(2, 131.0, 100.0, 31.0, taxes = taxes)
        val invoices = listOf(mixed, overlap)
        val ledger = writer(temporaryFolder.root, invoices).generateLedger {}
        assertEquals(listOf(2L), ledger.stats.excludedIds)
        val amounts = ledger.file.readLines().drop(1).map { it.split(';')[5].trim('"').replace(',', '.').toBigDecimal() }
        assertEquals(2, amounts.size)
        assertEquals(java.math.BigDecimal("200.99"), amounts.reduce(java.math.BigDecimal::add))
        val summary = VatSummaryCalculator.summary(VatPeriodCalculator.quarter(2026, 4), "EUR", invoices, emptyList())
        assertEquals(java.math.BigDecimal("200.00"), summary.input.base)
        assertEquals(1, summary.totalExcluded)
    }

    @Test
    fun `libro parte por tipo de IVA, calcula solo con total coherente y excluye lo que no cuadra`() = runTest {
        val root = Files.createTempDirectory("finai-ledger").toFile()
        try {
            val mixed = invoice(
                id = 145, total = 202.0, base = 175.0, quota = 27.0, rate = null,
                taxes = listOf(tax(21.0, 100.0, 21.0), tax(10.0, 50.0, 5.0), tax(4.0, 25.0, 1.0))
            )
            val calculated = invoice(id = 200, total = 121.0)
            val withoutData = invoice(id = 201, total = 50.0, rate = null)
            val incoherent = invoice(id = 202, total = 50.0, base = 100.0, quota = 21.0)
            val documented = invoice(id = 203, total = 121.0, base = 100.0, quota = 21.0)
            val incompleteCharge = invoice(
                id = 205, total = 121.0, rate = 21.0,
                taxes = listOf(DocumentTax(name = "IVA", rate = 21.0, base = null, amount = 21.0))
            )
            val income = invoice(id = 204, total = 500.0, type = InvoiceType.INGRESO)

            val filter = ReportFilter(
                startInclusive = LocalDate.of(2026, 10, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                endExclusive = LocalDate.of(2027, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            )
            val result = writer(root, listOf(mixed, calculated, withoutData, incoherent, documented, incompleteCharge, income))
                .generateLedger(filter) {}

            val lines = result.file.readText().removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
            assertEquals("FinAI_libro-recibidas_2026-4T.csv", result.file.name)
            assertEquals(24, lines.first().split(';').size)
            assertEquals("\"Proveedor\"", lines.first().split(';')[4])
            assertTrue(lines.first().endsWith("\"dato_fiscal\""))
            assertTrue(lines.all { it.split(';').size == 24 })

            // 3 de la mixta + 1 documentada; sin desglose (200, 201, 205) e incoherente (202) se excluyen.
            assertEquals(5, lines.size) // cabecera + 4 filas
            // El id es la columna 1 del CSV: comparar el campo, no un substring de la línea
            // (los importes, el desglose fiscal o las fechas pueden contener los mismos dígitos).
            fun invoiceId(line: String): String = line.split(';')[1].trim('"')
            val dataRows = lines.drop(1)
            val ids = dataRows.map(::invoiceId)
            assertEquals(3, ids.count { it == "145" })
            assertEquals(0, ids.count { it == "200" })
            assertEquals(1, ids.count { it == "203" })
            assertEquals(0, ids.count { it == "205" })
            assertTrue(ids.none { it == "204" })
            assertTrue(lines.none { it.contains("Filtros") })
            assertTrue(lines.none { it.contains("Total Gastos") })

            val mixedLines = dataRows.filter { invoiceId(it) == "145" }
            assertTrue(mixedLines.all { it.endsWith("\"documento\"") })
            assertTrue(mixedLines.any { it.contains("\"21,00\"") })
            assertTrue(mixedLines.any { it.contains("\"10,00\"") })
            assertTrue(mixedLines.any { it.contains("\"4,00\"") })

            assertEquals(listOf("27,00", "", ""), mixedLines.map { it.split(';')[21].trim('"') })
            assertEquals(listOf("175,00", "", ""), mixedLines.map { it.split(';')[22].trim('"') })
            assertEquals(2, result.stats.includedInvoices)
            assertEquals(4, result.stats.excludedInvoices)
            assertEquals(listOf(200L, 201L, 202L, 205L), result.stats.excludedIds)
            assertEquals(4, result.stats.documentRows)
            assertEquals(0, result.stats.calculatedRows)
            assertEquals(0, result.stats.calculatedInvoices)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `libro incluye factura con retencion IRPF y total neto y no inventa base si falta desglose`() = runTest {
        val root = Files.createTempDirectory("finai-ledger-irpf").toFile()
        try {
            val netWithholding = invoice(id = 301, total = 106.0, base = 100.0, quota = 21.0, rate = 21.0)
                .copy(irpfPercent = 15.0)
            val missingBreakdownWithIrpf = invoice(id = 302, total = 106.0, base = null, quota = null, rate = 21.0)
                .copy(irpfPercent = 15.0)
            val filter = ReportFilter(
                startInclusive = LocalDate.of(2026, 10, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                endExclusive = LocalDate.of(2027, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            )
            val result = writer(root, listOf(netWithholding, missingBreakdownWithIrpf)).generateLedger(filter) {}
            val lines = result.file.readText().removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
            assertEquals(2, lines.size)
            assertTrue(lines[1].contains("301"))
            assertTrue(lines[1].contains("\"100,00\""))
            assertTrue(lines[1].contains("\"21,00\""))
            assertEquals(listOf(302L), result.stats.excludedIds)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `csv libro y resumen de iva coinciden cuando un gasto tiene base y cuota nulas`() = runTest {
        val root = Files.createTempDirectory("finai-csv-vat").toFile()
        try {
            val documented = invoice(id = 401, total = 121.0, base = 100.0, quota = 21.0, rate = 21.0)
            val editedNullBreakdown = invoice(id = 402, total = 242.0, base = null, quota = null, rate = 21.0)
            val start = LocalDate.of(2026, 10, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val end = LocalDate.of(2027, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val filter = ReportFilter(startInclusive = start, endExclusive = end)
            val ledger = writer(root, listOf(documented, editedNullBreakdown)).generateLedger(filter) {}
            val period = VatPeriodCalculator.quarter(2026, 4, java.util.TimeZone.getDefault())
            val summary = VatSummaryCalculator.summary(
                period = period, currency = "EUR",
                invoices = listOf(documented, editedNullBreakdown),
                incomes = emptyList()
            )
            assertEquals(1, ledger.stats.includedInvoices)
            assertEquals(listOf(402L), ledger.stats.excludedIds)
            assertEquals(1, summary.input.documents)
            assertEquals(java.math.BigDecimal("100.00"), summary.input.base)
            assertEquals(java.math.BigDecimal("21.00"), summary.input.quota)
            assertEquals(java.math.BigDecimal("-21.00"), summary.result)
            assertEquals(1, summary.excluded[VatExclusion.MISSING_TAX_DATA])
        } finally {
            root.deleteRecursively()
        }
    }
}
