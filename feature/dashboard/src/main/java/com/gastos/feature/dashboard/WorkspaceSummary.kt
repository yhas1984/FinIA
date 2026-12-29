package com.gastos.feature.dashboard

import com.gastos.domain.model.*
import com.gastos.repository.ExchangeRateProvider
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

enum class ReviewIssue { RECEIPT, AMOUNT, SCOPE, TAX, RATE, FOREIGN }
data class PendingDocument(val reference: MovementReference, val name: String, val issue: ReviewIssue)
data class QuarterOverview(
    val expenses: Double? = null,
    val income: Double? = null,
    val documents: Int = 0,
    val pending: List<PendingDocument> = emptyList(),
    val excluded: List<PendingDocument> = emptyList()
) {
    val reviewed: Int get() = documents - pending.size - excluded.size
}

internal fun quarterOverview(
    invoices: List<Invoice>, incomes: List<Income>, rates: ExchangeRateProvider, currency: String,
    year: Int, quarter: Int, cutoff: Long = System.currentTimeMillis()
): QuarterOverview {
    val zone = ZoneId.of("Europe/Madrid")
    val first = YearMonth.of(year, 1 + (quarter - 1) * 3)
    fun start(month: YearMonth) = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val period = start(first) until start(first.plusMonths(3))
    val spent = invoices.filter { it.fecha <= cutoff && it.fecha in period && it.tipo == InvoiceType.GASTO && it.activityScope != FiscalActivity.PERSONAL }
    val earned = mergeIncomes(invoices, incomes).filter { it.fecha <= cutoff && it.fecha in period && it.activityScope != FiscalActivity.PERSONAL }
    val pending = mutableListOf<PendingDocument>()
    val excluded = mutableListOf<PendingDocument>()
    fun checkDocument(ref: MovementReference, name: String, record: MoneyRecord, scope: FiscalActivity,
                      receipt: Boolean, review: Boolean, unknownTax: Boolean) {
        val issue = when {
            rates.convert(record.amount, record.currency, currency) == null -> ReviewIssue.RATE
            review || !record.amount.isFinite() || record.amount == 0.0 -> ReviewIssue.AMOUNT
            scope == FiscalActivity.UNKNOWN -> ReviewIssue.SCOPE
            !record.currency.equals("EUR", true) -> ReviewIssue.FOREIGN
            !receipt -> ReviewIssue.RECEIPT
            unknownTax -> ReviewIssue.TAX
            else -> return
        }
        val group = if (issue == ReviewIssue.FOREIGN) excluded else pending
        group.add(PendingDocument(ref, name, issue))
    }
    spent.forEach {
        checkDocument(it.movementReference(), it.proveedor, it.moneyRecord(), it.activityScope,
            !it.imagenUri.isNullOrBlank() || !it.driveFileId.isNullOrBlank(), false,
            it.vatTreatment == TaxTreatment.UNKNOWN || it.vatDeductible == VatDeductible.UNKNOWN ||
                it.documentKind == InvoiceDocumentKind.UNKNOWN || it.ledgerTaxes().isEmpty())
    }
    earned.forEach {
        checkDocument(it.movementReference(), it.concepto, it.moneyRecord(), it.activityScope,
            !it.imagenUri.isNullOrBlank() || !it.driveFileId.isNullOrBlank(), it.needsBaseReview,
            it.vatTreatment == TaxTreatment.UNKNOWN || it.taxes.size > 1 && it.fiscalCharges().ambiguousBase)
    }
    fun total(records: List<MoneyRecord>) = rates.summarize(records, currency).takeUnless { it.isPartial }?.amount
    return QuarterOverview(
        total(spent.filter { it.activityScope == FiscalActivity.BUSINESS }.map { it.moneyRecord() }),
        total(earned.filter { it.activityScope == FiscalActivity.BUSINESS }.map { it.moneyRecord() }),
        spent.size + earned.size, pending, excluded)
}

/** A suggestion, never a new transaction. Require three consecutive equal monthly charges. */
internal fun recurringExpenses(rows: List<Invoice>, current: MonthRef, zone: ZoneId = ZoneId.systemDefault()): List<Invoice> {
    val month = YearMonth.of(current.year, current.month)
    fun date(row: Invoice) = YearMonth.from(Instant.ofEpochMilli(row.fecha).atZone(zone))
    return rows.asSequence().filter { it.tipo == InvoiceType.GASTO && it.total > 0 && it.proveedor.isNotBlank() &&
        date(it) in month.minusMonths(3)..month }
        .groupBy { Triple(it.proveedor.trim().lowercase(Locale.ROOT), it.total, it.moneda) }
        .values.mapNotNull { group ->
            val periods = group.groupBy(::date)
            val last = if (month in periods) month else month.minusMonths(1)
            if ((0L..2L).all { periods[last.minusMonths(it)]?.size == 1 }) periods[last]?.single() else null
        }.sortedByDescending { it.fecha }
}
