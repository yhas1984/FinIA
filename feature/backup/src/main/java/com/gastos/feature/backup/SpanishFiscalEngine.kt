package com.gastos.feature.backup

import com.gastos.domain.model.FiscalActivity
import com.gastos.domain.model.Income
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.TaxEffect
import com.gastos.domain.model.mergeIncomes
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Calendar
import java.util.TimeZone

/**
 * Datos manuales del 303/130. Se guardan por (año, trimestre) fuera del libro; las celdas de
 * Trimestres son de solo lectura.
 */
data class FiscalManualInputs(
    val year: Int,
    val quarter: Int,
    val amortizations: BigDecimal = ZERO_MONEY,
    val hardToJustify: BigDecimal = ZERO_MONEY,
    val previous130Payments: BigDecimal = ZERO_MONEY,
    val vatCompensation: BigDecimal = ZERO_MONEY
)

/** Una línea de tipo del 303: casillas de base y cuota, y su importe. */
data class Fiscal303Line(
    val rate: BigDecimal,
    val baseBox: String,
    val quotaBox: String,
    val base: BigDecimal,
    val quota: BigDecimal
)

data class Fiscal303(
    val lines: List<Fiscal303Line>,
    val outputBase: BigDecimal,
    val outputQuota: BigDecimal,
    val exemptBase: BigDecimal,
    val outOfScopeBase: BigDecimal,
    val inputTotal: BigDecimal,
    val inputLines: List<VatRateLine>,
    val result46: BigDecimal,
    val compensation110: BigDecimal,
    val applied78: BigDecimal,
    val result69: BigDecimal,
    val boxes: Map<String, BigDecimal> = emptyMap(),
    val recargo150: BigDecimal = ZERO_MONEY,
    val recargo151: BigDecimal = ZERO_MONEY,
    val recargo152: BigDecimal = ZERO_MONEY
)

data class Fiscal130(
    val income01: BigDecimal,
    val expenses02: BigDecimal,
    val net03: BigDecimal,
    val rate20_04: BigDecimal,
    val previous05: BigDecimal,
    val withholdings06: BigDecimal,
    val result07: BigDecimal,
    val unclassified: Int = 0
)

data class QuarterFiscalSummary(
    val period: VatPeriod,
    val currency: String = "EUR",
    val v303: Fiscal303,
    val v130: Fiscal130,
    val manual: FiscalManualInputs,
    val notIncluded: List<String> = NOT_INCLUDED,
    val warnings: List<String> = emptyList()
) {
    companion object {
        val NOT_INCLUDED = listOf(
            "Canarias, Ceuta y Melilla y territorios forales",
            "Recargo de equivalencia y módulos",
            "Operaciones intracomunitarias y exportaciones",
            "Prorrata, bienes de inversión y criterio de caja",
            "Moneda extranjera",
            "Casillas 13–19 del modelo 130"
        )
    }
}

/**
 * Motor único del bloque fiscal español para app, PDF, CSV y libro.
 * Reglas del MVP: España peninsular/Baleares, autónomo, régimen general, estimación directa,
 * actividades no agrícolas, EUR y Europe/Madrid. No presenta modelos ni sustituye al gestor.
 */
object SpanishFiscalEngine {
    private val MADRID: TimeZone = TimeZone.getTimeZone("Europe/Madrid")
    private val TWENTY = BigDecimal("20")

    fun calculate(
        year: Int,
        quarter: Int,
        invoices: List<Invoice>,
        incomes: List<Income>,
        manual: FiscalManualInputs = FiscalManualInputs(year, quarter)
    ): QuarterFiscalSummary {
        require(quarter in 1..4) { "trimestre fuera de rango" }
        val period = VatPeriodCalculator.quarter(year, quarter, MADRID)
        val mergedIncomes = mergeIncomes(invoices, incomes)
        // 303: solo gastos de actividad con IVA deducible. Un gasto NO deducible no entra en la 45;
        // su IVA se suma a la base del 130. Las facturas emitidas van por mergedIncomes para no
        // duplicar el ingreso legacy y la factura con el mismo UUID.
        val expenseInvoices = invoices.filter {
            it.tipo == InvoiceType.GASTO && it.activityScope != FiscalActivity.PERSONAL &&
                it.vatDeductible != com.gastos.domain.model.VatDeductible.NO
        }
        val vat = VatSummaryCalculator.summary(
            period = period,
            currency = "EUR",
            invoices = expenseInvoices,
            incomes = mergedIncomes.filter { it.activityScope != FiscalActivity.PERSONAL },
            fiscalConfig = null
        )
        val v303 = build303(vat, manual)
        val v130 = build130(year, quarter, invoices, incomes, manual)
        val warnings = vat.output.lines
            .filter { line -> line.base.signum() != 0 || line.quota.signum() != 0 }
            .filter { line -> line.rate.compareTo(BigDecimal("21")) != 0 && line.rate.compareTo(BigDecimal("10")) != 0 &&
                line.rate.compareTo(BigDecimal("4")) != 0 && line.rate.signum() != 0 }
            .map { line -> "Tipo ${line.rate.stripTrailingZeros().toPlainString()} % fuera del MVP; revisa el documento" }
            .distinct()
        return QuarterFiscalSummary(period = period, v303 = v303, v130 = v130, manual = manual, warnings = warnings)
    }

    private fun build303(vat: FiscalSummary, manual: FiscalManualInputs): Fiscal303 {
        val rateBoxes = listOf(
            BigDecimal("21") to ("01" to "02"),
            BigDecimal("10") to ("03" to "04"),
            BigDecimal("4") to ("05" to "06"),
            BigDecimal.ZERO to ("07" to "08")
        )
        val lines = rateBoxes.map { (rate, boxPair) ->
            val line = vat.output.lines.firstOrNull { it.rate.compareTo(rate) == 0 }
            Fiscal303Line(
                rate = rate.setScale(2, RoundingMode.HALF_UP),
                baseBox = boxPair.first,
                quotaBox = boxPair.second,
                base = line?.base ?: ZERO_MONEY,
                quota = line?.quota ?: ZERO_MONEY
            )
        }
        val result46 = vat.output.quota.subtract(vat.input.quota).setScale(2, RoundingMode.HALF_UP)
        val compensation = manual.vatCompensation.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
        val applied = compensation.min(result46.max(BigDecimal.ZERO)).setScale(2, RoundingMode.HALF_UP)
        val result69 = result46.subtract(applied).setScale(2, RoundingMode.HALF_UP)
        val boxes = buildMap {
            lines.forEach { line ->
                put(line.baseBox, line.base)
                put(line.quotaBox, line.quota)
            }
            put("09", vat.output.base)
            put("150", ZERO_MONEY)
            put("151", ZERO_MONEY)
            put("152", ZERO_MONEY)
            put("27", vat.output.quota)
            put("45", vat.input.quota)
            put("46", result46)
            put("110", compensation)
            put("78", applied)
            put("69", result69)
            // 60-63 are informational/cash-criteria boxes outside the MVP. Do not publish
            // compensation or result amounts there; exempt and out-of-scope bases are explicit.
        }
        return Fiscal303(
            lines = lines,
            outputBase = vat.output.base,
            outputQuota = vat.output.quota,
            exemptBase = vat.outputExemptBase,
            outOfScopeBase = vat.outputOutOfScopeBase,
            inputTotal = vat.input.quota,
            inputLines = vat.input.lines,
            result46 = result46,
            compensation110 = compensation,
            applied78 = applied,
            result69 = result69,
            boxes = boxes,
            recargo150 = ZERO_MONEY,
            recargo151 = ZERO_MONEY,
            recargo152 = ZERO_MONEY
        )
    }

    private fun build130(
        year: Int,
        quarter: Int,
        invoices: List<Invoice>,
        incomes: List<Income>,
        manual: FiscalManualInputs
    ): Fiscal130 {
        val start = startOfYear(year)
        val end = VatPeriodCalculator.quarter(year, quarter, MADRID).endExclusive
        fun inPeriod(timestamp: Long) = timestamp >= start && timestamp < end

        val activityIncomes = mergeIncomes(invoices, incomes)
            .filter { it.activityScope == FiscalActivity.BUSINESS && inPeriod(it.fecha) && it.moneda.equals("EUR", true) }
        val unclassifiedIncomes = mergeIncomes(invoices, incomes).count {
            it.activityScope == FiscalActivity.UNKNOWN && inPeriod(it.fecha) && it.moneda.equals("EUR", true)
        }
        val income01 = activityIncomes.fold(ZERO_MONEY) { acc, income ->
            acc.add(baseOf(income))
        }.setScale(2, RoundingMode.HALF_UP)
        val withholdings06 = activityIncomes.fold(ZERO_MONEY) { acc, income ->
            acc.add(withholdingOf(income))
        }.setScale(2, RoundingMode.HALF_UP)

        val expenses = invoices
            .filter {
                it.tipo == InvoiceType.GASTO && it.activityScope == FiscalActivity.BUSINESS &&
                    inPeriod(it.fecha) && it.moneda.equals("EUR", true)
            }
            .fold(ZERO_MONEY) { acc, invoice -> acc.add(expenseOf(invoice)) }
        val expenses02 = expenses
            .add(manual.amortizations.max(BigDecimal.ZERO))
            .add(manual.hardToJustify.max(BigDecimal.ZERO))
            .setScale(2, RoundingMode.HALF_UP)
        val net03 = income01.subtract(expenses02).setScale(2, RoundingMode.HALF_UP)
        val rate04 = if (net03.signum() > 0) {
            net03.multiply(TWENTY).divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
        } else ZERO_MONEY
        val previous05 = manual.previous130Payments.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
        val result07 = rate04.subtract(previous05).subtract(withholdings06).setScale(2, RoundingMode.HALF_UP)
        return Fiscal130(
            income01 = income01,
            expenses02 = expenses02,
            net03 = net03,
            rate20_04 = rate04,
            previous05 = previous05,
            withholdings06 = withholdings06,
            result07 = result07,
            unclassified = unclassifiedIncomes
        )
    }

    private fun startOfYear(year: Int): Long = Calendar.getInstance(MADRID).apply {
        clear()
        set(year, Calendar.JANUARY, 1, 0, 0, 0)
    }.timeInMillis

    private fun baseOf(income: Income): BigDecimal {
        val components = VatSummaryCalculator.incomeComponents(income)
        val bases = components.taxable.map { it.base }
        val componentBase = if (bases.isNotEmpty()) bases.fold(ZERO_MONEY) { acc, value -> acc.add(value) } else ZERO_MONEY
        if (componentBase.signum() > 0) return componentBase
        val evidence = income.evidence?.document?.taxBase
        if (evidence != null && evidence > 0.0) return VatSummaryCalculator.money(evidence)
        // 0 % sin desglose o evidencia: el importe del ingreso es la base informativa.
        return VatSummaryCalculator.money(income.monto)
    }

    private fun withholdingOf(income: Income): BigDecimal {
        income.evidence?.document?.withholdingAmount?.let { return VatSummaryCalculator.money(it) }
        val fromTaxes = income.taxes.filter { it.effect == TaxEffect.WITHHOLDING }.mapNotNull { it.amount }
        if (fromTaxes.isNotEmpty()) {
            return fromTaxes.fold(ZERO_MONEY) { acc, value -> acc.add(VatSummaryCalculator.money(value)) }
        }
        return ZERO_MONEY
    }

    private fun expenseOf(invoice: Invoice): BigDecimal {
        val chargeBases = invoice.taxes.filter { it.effect == TaxEffect.CHARGE }.mapNotNull { it.base }
        val gross = invoice.total
        val rate = invoice.ivaPercent
        val derivedBase = if (rate != null && rate > 0.0) gross / (1.0 + rate / 100.0) else gross
        val base = invoice.baseImponible
            ?: chargeBases.takeIf { it.isNotEmpty() }?.fold(0.0) { acc, value -> acc + value }
            ?: derivedBase
        val chargeAmounts = invoice.taxes.filter { it.effect == TaxEffect.CHARGE }.mapNotNull { it.amount }
        val vat = invoice.cuotaIva
            ?: chargeAmounts.takeIf { it.isNotEmpty() }?.fold(0.0) { acc, value -> acc + value }
            ?: if (rate != null && rate > 0.0) base * rate / 100.0 else 0.0
        val includeVat = invoice.vatDeductible == com.gastos.domain.model.VatDeductible.NO
        return VatSummaryCalculator.money(base + if (includeVat) vat else 0.0)
    }
}
