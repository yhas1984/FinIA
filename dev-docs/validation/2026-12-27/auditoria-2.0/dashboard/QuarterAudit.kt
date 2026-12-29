package com.gastos.feature.dashboard

import com.gastos.domain.model.*
import com.gastos.repository.ExchangeRateProvider
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant
import java.time.ZoneId
import org.junit.Test

class QuarterAudit {
    private val rates = object : ExchangeRateProvider {
        override val rates = MutableStateFlow(mapOf("EUR" to 1.0, "USD" to 1.25))
        override val lastUpdated = MutableStateFlow<Long?>(null)
        override suspend fun refresh() = Unit
        override fun convert(amount: Double, from: String, to: String): Double? = when {
            from == to -> amount
            from == "USD" && to == "EUR" -> amount / 1.25
            else -> null
        }
    }
    private fun expense(at: String) = Invoice(id=1, fecha=Instant.parse(at).toEpochMilli(),
        proveedor="QA", tipo=InvoiceType.GASTO, total=100.0, moneda="EUR", imagenUri="synthetic",
        vatTreatment=TaxTreatment.TAXABLE, vatDeductible=VatDeductible.YES, activityScope=FiscalActivity.BUSINESS)
    private fun show(example: String, row: Invoice, zone: String="Europe/Madrid") {
        val previous = java.util.TimeZone.getDefault()
        val x = try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(ZoneId.of(zone)))
            quarterOverview(listOf(row), emptyList(), rates, "EUR", 2026, 4,
                Instant.parse("2026-12-27T12:00:00Z").toEpochMilli())
        } finally { java.util.TimeZone.setDefault(previous) }
        println("probe=$example zone=$zone documents=${x.documents} expense=${x.expenses} pending=${x.pending.map {it.issue}} excluded=${x.excluded.map {it.issue}}")
    }

    @Test fun observe() {
        val boundary = expense("2026-09-30T22:30:00Z")
        show("boundary",boundary)
        show("boundary",boundary,"Atlantic/Canary")
        val bill = expense("2026-11-07T12:00:00Z")
        show("unknown-activity",bill.copy(activityScope=FiscalActivity.UNKNOWN))
        show("foreign",bill.copy(moneda="USD"))
        show("no-base-or-tax",bill)
        show("after-audit",expense("2026-12-30T09:00:00Z"))
    }
}
