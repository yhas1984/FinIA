package com.gastos.feature.dashboard

import com.gastos.domain.model.*
import com.gastos.repository.ExchangeRateProvider
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class WorkspaceSummaryTest {
    private val zone = ZoneOffset.UTC
    private val rates = object : ExchangeRateProvider {
        override val rates = MutableStateFlow(mapOf("EUR" to 1.0))
        override val lastUpdated = MutableStateFlow<Long?>(null)
        override suspend fun refresh() = Unit
        override fun convert(amount: Double, from: String, to: String) = if (from == to) amount else null
    }
    private fun date(value: String) = LocalDate.parse(value).atStartOfDay(zone).toInstant().toEpochMilli()
    private fun bill(value: String, id: Long = 1) = Invoice(id = id, fecha = date(value), proveedor = "Rent",
        total = 100.0, activityScope = FiscalActivity.BUSINESS, tipo = InvoiceType.GASTO)
    private fun quarter(vararg rows: Invoice) =
        quarterOverview(rows.toList(), emptyList(), rates, "EUR", 2026, 4, Long.MAX_VALUE)

    @Test fun excludesPersonalAndOtherQuarters() {
        val data = quarter(bill("2026-09-30"), bill("2026-10-01", 2), bill("2026-12-31", 3),
            bill("2027-01-01", 4), bill("2026-10-01", 5).copy(activityScope = FiscalActivity.PERSONAL))
        assertEquals(2, data.documents)
        assertEquals(200.0, data.expenses)
        assertEquals(listOf(ReviewIssue.RECEIPT, ReviewIssue.RECEIPT), data.pending.map { it.issue })
    }

    @Test fun missingRateNeverLooksLikeAnExactBalance() {
        val data = quarter(bill("2026-10-01"), bill("2026-10-02", 2).copy(moneda = "MXN"))
        assertNull(data.expenses)
        assertEquals(ReviewIssue.RATE, data.pending.last().issue)
    }

    @Test fun legacyIncomeIsNotCountedTwice() {
        val row = bill("2026-11-01").copy(tipo = InvoiceType.INGRESO)
        val data = quarterOverview(listOf(row), listOf(row.toIncome()), rates, "EUR", 2026, 4, Long.MAX_VALUE)
        assertEquals(1, data.documents)
        assertEquals(100.0, data.income)
        assertEquals(0.0, data.expenses)
    }

    @Test fun madridPeriodUsesTheSameCutoffOnEveryDevice() {
        val boundary = java.time.Instant.parse("2026-09-30T22:30:00Z").toEpochMilli()
        val data = quarterOverview(listOf(bill("2026-10-01").copy(fecha = boundary),
            bill("2026-10-01", 2).copy(fecha = boundary + 1)), emptyList(), rates, "EUR", 2026, 4, boundary)
        assertEquals(1, data.documents)
        assertEquals(100.0, data.expenses)
    }

    @Test fun incompleteOrUnclassifiedExpenseIsNotReviewed() {
        val row = bill("2026-11-01").copy(imagenUri = "qa", vatTreatment = TaxTreatment.TAXABLE,
            vatDeductible = VatDeductible.YES, documentKind = InvoiceDocumentKind.COMPLETA)
        val data = quarter(row, row.copy(id = 2, activityScope = FiscalActivity.UNKNOWN),
            row.copy(id = 3, total = 121.0, baseImponible = 100.0, ivaPercent = 21.0, cuotaIva = 21.0))
        assertEquals(221.0, data.expenses)
        assertEquals(1, data.reviewed)
        assertEquals(listOf(ReviewIssue.TAX, ReviewIssue.SCOPE), data.pending.map { it.issue })
    }

    @Test fun recurringChargesRequireConsecutiveMonthsSameCurrencyAndNoDuplicates() {
        val rows = listOf(bill("2026-11-01"), bill("2026-12-01", 2), bill("2027-01-01", 3))
        fun detect(items: List<Invoice>) = recurringExpenses(items, MonthRef(2027, 1), zone)
        assertEquals(listOf(rows.last()), detect(rows))
        assertTrue(detect(rows.drop(1)).isEmpty())
        assertTrue(detect(rows + rows.last()).isEmpty())
        assertTrue(detect(rows.take(2) + rows.last().copy(moneda = "JPY")).isEmpty())
    }
}
