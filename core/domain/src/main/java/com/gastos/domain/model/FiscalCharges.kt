package com.gastos.domain.model

import java.math.BigDecimal
import java.math.RoundingMode

val DocumentTax.isSurcharge: Boolean
    get() = effect == TaxEffect.CHARGE && (name?.contains("recargo", ignoreCase = true) == true ||
        name?.contains("surcharge", ignoreCase = true) == true)

/** Printed components are kept intact in the original JSON and the taxes sheet. */
class FiscalCharges(
    taxes: List<DocumentTax>,
    private val total: Double,
    private val declaredBase: Double?,
    private val withholdingRate: Double,
    withholdingAmount: Double?,
    currency: String
) {
    val primary = taxes.filter { it.effect == TaxEffect.CHARGE && !it.isSurcharge }
    val surcharges = taxes.filter { it.isSurcharge }
    private val tolerance = DocumentTaxes.tolerance(currency)
    private val withholding = taxes.filter {
        it.effect == TaxEffect.WITHHOLDING &&
            it.treatment != TaxTreatment.EXEMPT && it.treatment != TaxTreatment.OUT_OF_SCOPE
    }.takeIf { it.isNotEmpty() }?.let { DocumentTaxes.total(it, TaxEffect.WITHHOLDING) }
        ?: withholdingAmount

    val surcharge = DocumentTaxes.total(surcharges, TaxEffect.CHARGE)
    val quota = DocumentTaxes.total(primary, TaxEffect.CHARGE)

    fun reconciles(base: Double, tax: Double): Boolean {
        val gross = BigDecimal.valueOf(base) + BigDecimal.valueOf(tax) +
            (DocumentTaxes.decimal(surcharge) ?: return false)
        val difference = gross - BigDecimal.valueOf(total)
        val retained = withholding ?: (base * withholdingRate / 100.0)
        return difference.abs() <= tolerance ||
            (retained > 0 && (difference - BigDecimal.valueOf(retained)).abs() <= tolerance)
    }

    // Equal amounts alone cannot distinguish independent lines from overlapping tax bases.
    // Leave ambiguous details out of additive VAT totals instead of inventing a split.
    val ambiguousBase: Boolean
        get() {
            if (primary.size < 2) return false
            val amounts = primary.map { tax ->
                tax.base ?: tax.rate?.takeIf { it > 0.0 }?.let { rate ->
                    tax.amount?.let { amount -> amount * 100.0 / rate }
                } ?: return true
            }
            val sum = amounts.sum()
            if (quota != null && reconciles(sum, quota)) return false
            // Some older documents have only the first line in the aggregate fields. Preserve
            // distinct, itemized VAT rates in that case, but never combine unrelated tax bases.
            val sameTax = primary.map { it.name?.trim()?.lowercase() }.distinct().singleOrNull()
            val separateRates = primary.mapNotNull { it.rate }.distinct().size == primary.size
            val distinctBases = amounts.map { BigDecimal.valueOf(it).setScale(tolerance.scale(), RoundingMode.HALF_UP) }
                .distinct().size == amounts.size
            val partialAggregate = declaredBase != null && declaredBase in amounts &&
                primary.any { it.base == declaredBase && it.amount != null && reconciles(declaredBase, requireNotNull(it.amount)) }
            return !(sameTax in setOf("iva", "vat") && separateRates && distinctBases && partialAggregate)
        }

    val base: Double?
        get() {
            if (primary.isEmpty() || primary.any { it.base == null }) return declaredBase
            val sum = primary.sumOf { requireNotNull(it.base) }
            return when {
                quota != null && reconciles(sum, quota) -> sum
                ambiguousBase -> declaredBase?.takeIf { quota != null && reconciles(it, quota) }
                else -> if (primary.size > 1) sum else declaredBase ?: sum
            }
        }
}

fun Invoice.fiscalCharges() = FiscalCharges(
    taxes, total, baseImponible ?: evidence?.document?.taxBase, irpfPercent,
    evidence?.document?.withholdingAmount, moneda
)

fun Income.fiscalCharges() = FiscalCharges(
    taxes, monto, evidence?.document?.taxBase, irpfPercent, evidence?.document?.withholdingAmount, moneda
)

/** A CSV row and its review status must agree, including multi-rate documents. */
fun Invoice.ledgerTaxes(): List<DocumentTax> {
    if (!total.isFinite()) return emptyList()
    val charges = fiscalCharges()
    val primary = charges.primary
    val details = if (primary.isNotEmpty() && primary.all { it.rate != null && it.base != null && it.amount != null }) {
        primary
    } else {
        // An aggregate cannot describe several incomplete rates.
        if (primary.size > 1) return emptyList()
        listOf(DocumentTax(
            rate = ivaPercent ?: return emptyList(),
            base = baseImponible ?: return emptyList(),
            amount = cuotaIva ?: return emptyList()
        ))
    }
    if (details.any { it.rate?.isFinite() != true || it.base?.isFinite() != true || it.amount?.isFinite() != true }) return emptyList()
    val base = details.sumOf { requireNotNull(it.base) }
    val quota = details.sumOf { requireNotNull(it.amount) }
    return if (base.isFinite() && quota.isFinite() && charges.reconciles(base, quota)) details else emptyList()
}
