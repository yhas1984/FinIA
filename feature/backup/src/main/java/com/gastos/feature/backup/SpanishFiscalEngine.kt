package com.gastos.feature.backup

import com.gastos.domain.model.FiscalActivity
import com.gastos.domain.model.FiscalActivityType
import com.gastos.domain.model.FiscalTerritory
import com.gastos.domain.model.Income
import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceDocumentKind
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.IrpfRegime
import com.gastos.domain.model.SpanishFiscalSetup
import com.gastos.domain.model.TaxEffect
import com.gastos.domain.model.TaxTreatment
import com.gastos.domain.model.VatDeductible
import com.gastos.domain.model.mergeIncomes
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Calendar
import java.util.TimeZone

/**
 * Datos manuales del 303/130. Se guardan por (año, trimestre) fuera del libro; las celdas de
 * Trimestres son de solo lectura. La 05 se precarga de los trimestres anteriores y se puede
 * sobrescribir; la 15 es un saldo manual de negativos de la casilla 19.
 */
data class FiscalManualInputs(
    val year: Int,
    val quarter: Int,
    val amortizations: BigDecimal = ZERO_MONEY,
    val hardToJustifyAdjustment: BigDecimal = ZERO_MONEY,
    /** null = no se toca: la casilla 05 se precarga con las 07 positivas anteriores. */
    val previous130Payments: BigDecimal? = null,
    val vatCompensation: BigDecimal = ZERO_MONEY,
    val prior130NegativeBalance: BigDecimal = ZERO_MONEY
)

/** Casillas de un tipo del 303: 4 % = 01/02/03; 10 % = 04/05/06; 21 % = 07/08/09; 0 % = 150/151/152. */
data class Fiscal303Line(
    val rate: BigDecimal,
    val baseBox: String,
    val rateBox: String,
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
    val pending87: BigDecimal,
    val result69: BigDecimal,
    val result71: BigDecimal,
    val boxes: Map<String, BigDecimal> = emptyMap(),
    val unclassifiedExpenses: Int = 0,
    val unclassifiedIncomes: Int = 0,
    val outputBlock: VatBlock = VatBlock(),
    val inputBlock: VatBlock = VatBlock()
)

data class Fiscal130(
    val income01: BigDecimal,
    val expenses02: BigDecimal,
    val net03: BigDecimal,
    val rate04: BigDecimal,
    val ratePercent: BigDecimal,
    val previous05: BigDecimal,
    val previous05Automatic: BigDecimal,
    val withholdings06: BigDecimal,
    val result07: BigDecimal,
    val box12: BigDecimal,
    val minoracion13: BigDecimal,
    val box14: BigDecimal,
    val previousNegatives15: BigDecimal,
    val box16: BigDecimal,
    val box17: BigDecimal,
    val box18: BigDecimal,
    val result19: BigDecimal,
    val unclassified: Int = 0,
    val toReview: Int = 0,
    val exemptBy70: Boolean = false,
    val needsPreviousYearIncome: Boolean = false,
    val hardToJustifyRule: String? = null
) {
    /** Alias de compatibilidad para pantallas y tests anteriores. */
    val rate20_04: BigDecimal get() = rate04
}

data class QuarterFiscalSummary(
    val period: VatPeriod,
    val currency: String = "EUR",
    val v303: Fiscal303,
    val v130: Fiscal130,
    val manual: FiscalManualInputs,
    val supports303: Boolean = true,
    val supports130: Boolean = true,
    /** false = el usuario aún no ha confirmado su situación fiscal; no es «no soportado». */
    val setupConfirmed: Boolean = true,
    val setupWarning: String? = null,
    val parametersNote: String? = null,
    val notIncluded: List<String> = NOT_INCLUDED,
    val warnings: List<String> = emptyList()
) {
    companion object {
        val NOT_INCLUDED = listOf(
            "Canarias, Ceuta y Melilla y territorios forales: IGIC/IPSI/modelos forales",
            "Módulos (131), recargo de equivalencia, IVA simplificado (47–58), REAGP y criterio de caja",
            "Operaciones intracomunitarias, exportaciones, ISP, OSS y casillas 59/60/120/122/123/124",
            "Prorrata y bienes de inversión",
            "Moneda extranjera: se excluye con aviso, sin conversión",
            "Casilla 18 (complementarias) y regularización anual 390"
        )
    }
}

/**
 * Motor único del bloque fiscal español para app, PDF, CSV y libro.
 * Reglas del MVP: España peninsular/Baleares, autonomo persona física, régimen general,
 * estimación directa, actividad no agrícola, EUR y Europe/Madrid. No presenta modelos.
 */
object SpanishFiscalEngine {
    private val MADRID: TimeZone = TimeZone.getTimeZone("Europe/Madrid")
    private val TWENTY = BigDecimal("20")
    private val ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)

    private data class Boxes(val base: String, val rate: String, val quota: String)

    private val RATE_BOXES = listOf(
        BigDecimal("21") to Boxes("07", "08", "09"),
        BigDecimal("10") to Boxes("04", "05", "06"),
        BigDecimal("4") to Boxes("01", "02", "03"),
        BigDecimal.ZERO to Boxes("150", "151", "152")
    )

    fun calculate(
        year: Int,
        quarter: Int,
        invoices: List<Invoice>,
        incomes: List<Income>,
        manual: FiscalManualInputs = FiscalManualInputs(year, quarter),
        setup: SpanishFiscalSetup? = null
    ): QuarterFiscalSummary {
        require(quarter in 1..4) { "trimestre fuera de rango" }
        val period = VatPeriodCalculator.quarter(year, quarter, MADRID)
        val mergedIncomes = mergeIncomes(invoices, incomes)
        fun inPeriod(timestamp: Long) = timestamp >= period.startInclusive && timestamp < period.endExclusive

        val businessIncomes = mergedIncomes.filter {
            it.activityScope == FiscalActivity.BUSINESS && inPeriod(it.fecha) && it.moneda.equals("EUR", true)
        }
        val reviewIncomes = businessIncomes.filter { it.needsBaseReview }
        val activityIncomes = businessIncomes.filterNot { it.needsBaseReview }
        val unclassifiedIncomes = mergedIncomes.count {
            inPeriod(it.fecha) && it.moneda.equals("EUR", true) && (
                it.activityScope == FiscalActivity.UNKNOWN ||
                    (it.activityScope == FiscalActivity.BUSINESS && it.vatTreatment == TaxTreatment.UNKNOWN)
                )
        }
        val unclassifiedExpenses = invoices.count {
            it.tipo == InvoiceType.GASTO && inPeriod(it.fecha) && it.moneda.equals("EUR", true) && (
                it.activityScope == FiscalActivity.UNKNOWN ||
                    (it.activityScope == FiscalActivity.BUSINESS && (
                        it.vatDeductible == VatDeductible.UNKNOWN ||
                            it.documentKind == InvoiceDocumentKind.UNKNOWN ||
                            it.vatTreatment == TaxTreatment.UNKNOWN
                        ))
                )
        }
        val foreignDocuments = (invoices.map { it.fecha to it.moneda } + mergedIncomes.map { it.fecha to it.moneda })
            .count { (date, currency) -> inPeriod(date) && !currency.equals("EUR", true) }

        // 303: solo gastos de actividad, justificados y con IVA deducible = YES.
        val expenseInvoices = invoices.filter {
            it.tipo == InvoiceType.GASTO && it.activityScope == FiscalActivity.BUSINESS &&
                it.vatDeductible == VatDeductible.YES && inPeriod(it.fecha) &&
                it.moneda.equals("EUR", true) && it.documentKind != InvoiceDocumentKind.TICKET
        }
        // El resumen de IVA solo se usa para el devengado; el soportado se calcula con los
        // porcentajes de afectación de cada gasto.
        val outputVat = VatSummaryCalculator.summary(
            period = period,
            currency = "EUR",
            invoices = emptyList(),
            incomes = activityIncomes,
            fiscalConfig = null
        )
        val inputBlock = buildInput(expenseInvoices)
        val v303 = build303(outputVat, inputBlock, manual, unclassifiedExpenses, unclassifiedIncomes)
        val v130 = build130(year, quarter, invoices, incomes, manual, setup, reviewIncomes.size)
            .let { it.copy(unclassified = it.unclassified + unclassifiedIncomes + reviewIncomes.size) }

        val warnings = mutableListOf<String>()
        outputVat.output.lines
            .filter { line -> line.base.signum() != 0 || line.quota.signum() != 0 }
            .filter { line ->
                line.rate.compareTo(BigDecimal("21")) != 0 && line.rate.compareTo(BigDecimal("10")) != 0 &&
                    line.rate.compareTo(BigDecimal("4")) != 0 && line.rate.signum() != 0
            }
            .map { line -> "Tipo ${line.rate.stripTrailingZeros().toPlainString()} % fuera del MVP; revisa el documento" }
            .distinct()
            .forEach(warnings::add)
        if (unclassifiedExpenses > 0) warnings +=
            "$unclassifiedExpenses gastos sin clasificar no se han deducido · Revisar (marca actividad y IVA deducible)."
        if (unclassifiedIncomes > 0) warnings +=
            "$unclassifiedIncomes ingresos sin clasificar no se han contado en 303/130 · Revisar."
        if (reviewIncomes.isNotEmpty()) warnings +=
            "${reviewIncomes.size} ingresos antiguos sin base fiscal: «revisar base». No se ha adivinado si «monto» era base o cobrado."
        if (foreignDocuments > 0) warnings +=
            "$foreignDocuments documentos en otra moneda no incluidos en 303/130 (MVP solo EUR)."
        if (setup?.supports303 == false && setup.isConfirmed) setup.modelWarning()?.let(warnings::add)
        if (setup?.supports130 == false && setup.isConfirmed && setup.supports303) setup.modelWarning()?.let(warnings::add)
        if (year != 2026) warnings += "Parámetros $year: 20 % conservador; el RDL 43/2026 sigue pendiente de convalidación (posible 19 %)."
        if (setup?.irpfRegime == IrpfRegime.ED_SIMPLIFICADA && quarter == 4 && year == 2026)
            warnings += "4T 2026: difícil justificación al 10 % y tope 3.000 €, pendiente de convalidación del RDL 43/2026."
        if (v130.needsPreviousYearIncome)
            warnings += "Falta el rendimiento neto del año anterior: casilla 13 = 0 hasta que lo confirmes."

        return QuarterFiscalSummary(
            period = period,
            v303 = v303,
            v130 = v130,
            manual = manual,
            supports303 = setup?.supports303 ?: true,
            supports130 = setup?.supports130 ?: true,
            setupConfirmed = setup?.isConfirmed ?: true,
            setupWarning = setup?.modelWarning(),
            parametersNote = "303/130 estimado (orientativo) · parámetros $year" +
                if (year == 2026 && setup?.irpfRegime == IrpfRegime.ED_SIMPLIFICADA && quarter == 4)
                    " · RDL 43/2026 pendiente de convalidación" else "",
            warnings = warnings.distinct()
        )
    }

    private fun build303(
        vat: FiscalSummary,
        input: VatBlock,
        manual: FiscalManualInputs,
        unclassifiedExpenses: Int,
        unclassifiedIncomes: Int
    ): Fiscal303 {
        val lines = RATE_BOXES.map { (rate, boxes) ->
            val line = vat.output.lines.firstOrNull { it.rate.compareTo(rate) == 0 }
            Fiscal303Line(
                rate = rate.setScale(2, RoundingMode.HALF_UP),
                baseBox = boxes.base,
                rateBox = boxes.rate,
                quotaBox = boxes.quota,
                base = line?.base ?: ZERO,
                quota = line?.quota ?: ZERO
            )
        }
        val result27 = vat.output.quota.setScale(2, RoundingMode.HALF_UP)
        val result45 = input.quota.setScale(2, RoundingMode.HALF_UP)
        val result46 = result27.subtract(result45).setScale(2, RoundingMode.HALF_UP)
        val result64 = result46
        val percentage65 = BigDecimal("100.00")
        val result66 = result64.multiply(percentage65).divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
        val compensation = manual.vatCompensation.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
        val applied = compensation.min(result46.max(BigDecimal.ZERO)).setScale(2, RoundingMode.HALF_UP)
        val result69 = result66.subtract(applied).setScale(2, RoundingMode.HALF_UP)
        val result71 = result69
        val pending87 = compensation.subtract(applied).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
        val boxes = buildMap {
            lines.forEach { line ->
                put(line.baseBox, line.base)
                put(line.rateBox, line.rate)
                put(line.quotaBox, line.quota)
            }
            put("27", result27)
            put("28", input.base)
            put("29", input.quota)
            put("45", result45)
            put("46", result46)
            put("64", result64)
            put("65", percentage65)
            put("66", result66)
            put("110", compensation)
            put("78", applied)
            put("87", pending87)
            put("69", result69)
            put("71", result71)
            // 60–63 no se publican: no son un bloque de resultado. La compensación va en 110/78/87.
        }
        return Fiscal303(
            lines = lines,
            outputBase = vat.output.base,
            outputQuota = result27,
            exemptBase = vat.outputExemptBase,
            outOfScopeBase = vat.outputOutOfScopeBase,
            inputTotal = result45,
            inputLines = input.lines,
            result46 = result46,
            compensation110 = compensation,
            applied78 = applied,
            pending87 = pending87,
            result69 = result69,
            result71 = result71,
            boxes = boxes,
            unclassifiedExpenses = unclassifiedExpenses,
            unclassifiedIncomes = unclassifiedIncomes,
            outputBlock = vat.output,
            inputBlock = input
        )
    }

    /** IVA soportado deducible, respetando el porcentaje de afectación de cada gasto. */
    private fun buildInput(expenses: List<Invoice>): VatBlock {
        data class Accum(var base: BigDecimal, var quota: BigDecimal, var docs: MutableSet<Int>)
        val byRate = linkedMapOf<BigDecimal, Accum>()
        expenses.forEachIndexed { index, invoice ->
            val pct = invoice.vatDeductiblePct.coerceIn(0, 100)
            val components = VatSummaryCalculator.invoiceComponents(invoice).taxable
            if (components.isNotEmpty()) {
                components.forEach { component ->
                    val quota = component.quota.multiply(BigDecimal(pct))
                        .divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
                    val acc = byRate.getOrPut(component.rate.setScale(2, RoundingMode.HALF_UP)) {
                        Accum(ZERO, ZERO, mutableSetOf())
                    }
                    acc.base = acc.base.add(component.base)
                    acc.quota = acc.quota.add(quota)
                    acc.docs += index
                }
            } else {
                val base = invoice.baseImponible ?: invoice.evidence?.document?.taxBase
                val quota = invoice.cuotaIva ?: invoice.evidence?.document?.vatAmount
                val rate = invoice.ivaPercent
                if (base != null && quota != null && rate != null) {
                    val acc = byRate.getOrPut(BigDecimal(rate).setScale(2, RoundingMode.HALF_UP)) {
                        Accum(ZERO, ZERO, mutableSetOf())
                    }
                    val deductible = BigDecimal(quota).multiply(BigDecimal(pct))
                        .divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
                    acc.base = acc.base.add(VatSummaryCalculator.money(base))
                    acc.quota = acc.quota.add(deductible)
                    acc.docs += index
                }
            }
        }
        val lines = byRate.entries.sortedByDescending { it.key }.map { (rate, acc) ->
            VatRateLine(rate, acc.base.setScale(2, RoundingMode.HALF_UP),
                acc.quota.setScale(2, RoundingMode.HALF_UP), acc.docs.size)
        }
        return VatBlock(
            lines = lines,
            base = lines.fold(ZERO) { acc, line -> acc.add(line.base) }.setScale(2, RoundingMode.HALF_UP),
            quota = lines.fold(ZERO) { acc, line -> acc.add(line.quota) }.setScale(2, RoundingMode.HALF_UP),
            documents = expenses.size
        )
    }

    private fun build130(
        year: Int,
        quarter: Int,
        invoices: List<Invoice>,
        incomes: List<Income>,
        manual: FiscalManualInputs,
        setup: SpanishFiscalSetup?,
        toReview: Int
    ): Fiscal130 {
        val start = startOfYear(year)
        val merged = mergeIncomes(invoices, incomes)
        val ratePercent = TWENTY // 2026 y 2027 conservador; el RDL puede bajar al 19 % en 2027.
        val edSimplified = setup?.irpfRegime == IrpfRegime.ED_SIMPLIFICADA
        val previousNet = setup?.previousYearNetIncome
        val amortizations = manual.amortizations.max(BigDecimal.ZERO)

        fun monthEnd(q: Int): Long = VatPeriodCalculator.quarter(year, q, MADRID).endExclusive
        fun inUntil(timestamp: Long, q: Int) = timestamp >= start && timestamp < monthEnd(q)

        /**
         * Gastos de difícil justificación (art. 30.2 RIRPF) solo en EDS. La base es el rendimiento
         * corriente del ejercicio: 01 − gastos − amortizaciones, nunca el rendimiento del año
         * anterior (ese solo alimenta la casilla 13). El ajuste manual solo puede cubrir el tope
         * que quede libre y nunca se aplica si el rendimiento corriente es ≤ 0.
         */
        fun hardToJustify(q: Int, income01: BigDecimal, expenses: BigDecimal): BigDecimal {
            if (!edSimplified) return ZERO
            val pct: BigDecimal
            val cap: BigDecimal
            if (year == 2026 && q == 4) {
                pct = if (setup?.territory == FiscalTerritory.CEUTA) BigDecimal("15") else BigDecimal("10")
                cap = BigDecimal("3000")
            } else {
                pct = if (setup?.territory == FiscalTerritory.CEUTA) BigDecimal("10") else BigDecimal("5")
                cap = BigDecimal("2000")
            }
            val rendimiento = income01.subtract(expenses).subtract(amortizations)
                .max(BigDecimal.ZERO)
            if (rendimiento.signum() <= 0) return ZERO
            val automatic = rendimiento.multiply(pct).divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
                .min(cap)
            val remaining = cap.subtract(automatic).max(BigDecimal.ZERO)
            val adjustment = manual.hardToJustifyAdjustment.max(BigDecimal.ZERO).min(remaining)
            return automatic.add(adjustment).min(cap).setScale(2, RoundingMode.HALF_UP)
        }

        data class Partial(val income: BigDecimal, val expenses: BigDecimal, val withheld: BigDecimal, val unclassified: Int)

        fun partialFor(q: Int): Partial {
            val activityIncomes = merged.filter {
                it.activityScope == FiscalActivity.BUSINESS && !it.needsBaseReview &&
                    inUntil(it.fecha, q) && it.moneda.equals("EUR", true)
            }
            val income01 = activityIncomes.fold(ZERO) { acc, income -> acc.add(baseOf(income)) }
                .setScale(2, RoundingMode.HALF_UP)
            val withholdings = activityIncomes.fold(ZERO) { acc, income -> acc.add(withholdingOf(income)) }
                .setScale(2, RoundingMode.HALF_UP)
            var unclassified = 0
            val invoiceExpenses = invoices.filter {
                it.tipo == InvoiceType.GASTO && it.activityScope == FiscalActivity.BUSINESS &&
                    inUntil(it.fecha, q) && it.moneda.equals("EUR", true)
            }.fold(ZERO) { acc, invoice ->
                val value = expenseOf(invoice)
                if (value == null) { unclassified++; acc } else acc.add(value)
            }
            val hardToJustify = hardToJustify(q, income01, invoiceExpenses)
            val totalExpenses = invoiceExpenses
                .add(amortizations)
                .add(hardToJustify)
                .setScale(2, RoundingMode.HALF_UP)
            return Partial(income01, totalExpenses, withholdings, unclassified)
        }

        // La 05 es la suma de las 07 positivas de los trimestres anteriores del mismo año, que a su
        // vez ya llevan su propia 05. Se recalcula la cadena completa (01–07) sin recursión infinita.
        var autoPrevious = ZERO
        var current = partialFor(1)
        var current07 = ZERO
        for (q in 1..quarter) {
            current = partialFor(q)
            val rate04 = if (current.income.subtract(current.expenses).signum() > 0) {
                current.income.subtract(current.expenses).multiply(ratePercent)
                    .divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
            } else ZERO
            val previous = manual.previous130Payments?.setScale(2, RoundingMode.HALF_UP)
                ?: if (q == 1) ZERO else autoPrevious
            current07 = rate04.subtract(previous).subtract(current.withheld).setScale(2, RoundingMode.HALF_UP)
            if (q < quarter) autoPrevious = autoPrevious.add(current07.max(BigDecimal.ZERO))
            if (q == quarter) {
                val net03 = current.income.subtract(current.expenses).setScale(2, RoundingMode.HALF_UP)
                val rate04Value = rate04
                val previous05 = previous.setScale(2, RoundingMode.HALF_UP)
                val automatic05 = (if (quarter == 1) ZERO else autoPrevious).setScale(2, RoundingMode.HALF_UP)
                val box12 = current07.max(BigDecimal.ZERO)
                val minoracion = minoracion13(previousNet)
                val box14 = box12.subtract(minoracion)
                val box15 = if (box14.signum() > 0) {
                    manual.prior130NegativeBalance.max(BigDecimal.ZERO).min(box14).setScale(2, RoundingMode.HALF_UP)
                } else ZERO
                val box16 = ZERO
                val box17 = box14.subtract(box15).subtract(box16).setScale(2, RoundingMode.HALF_UP)
                val box18 = ZERO
                val result19 = box17.subtract(box18).setScale(2, RoundingMode.HALF_UP)
                val exempt = setup?.exempt130By70 == true &&
                    setup.activity in setOf(FiscalActivityType.PROFESIONAL, FiscalActivityType.AGRICOLA)
                return Fiscal130(
                    income01 = current.income,
                    expenses02 = current.expenses,
                    net03 = net03,
                    rate04 = rate04Value.setScale(2, RoundingMode.HALF_UP),
                    ratePercent = ratePercent,
                    previous05 = previous05,
                    previous05Automatic = automatic05,
                    withholdings06 = current.withheld,
                    result07 = current07,
                    box12 = box12,
                    minoracion13 = minoracion,
                    box14 = box14,
                    previousNegatives15 = box15,
                    box16 = box16,
                    box17 = box17,
                    box18 = box18,
                    result19 = result19,
                    unclassified = current.unclassified,
                    toReview = toReview,
                    exemptBy70 = exempt,
                    needsPreviousYearIncome = setup?.irpfRegime in setOf(
                        IrpfRegime.ED_NORMAL, IrpfRegime.ED_SIMPLIFICADA
                    ) && previousNet == null,
                    hardToJustifyRule = if (edSimplified) "difícil justificación automática" else null
                )
            }
        }
        error("trimestre fuera de rango")
    }

    private fun minoracion13(previousYearNetIncome: Double?): BigDecimal {
        val value = previousYearNetIncome ?: return ZERO
        return when {
            value <= 9_000.0 -> BigDecimal("100.00")
            value <= 10_000.0 -> BigDecimal("75.00")
            value <= 11_000.0 -> BigDecimal("50.00")
            value <= 12_000.0 -> BigDecimal("25.00")
            else -> ZERO
        }
    }

    private fun startOfYear(year: Int): Long = Calendar.getInstance(MADRID).apply {
        clear()
        set(year, Calendar.JANUARY, 1, 0, 0, 0)
    }.timeInMillis

    private fun baseOf(income: Income): BigDecimal {
        val explicit = income.evidence?.document?.taxBase
        if (explicit != null && explicit > 0.0) return VatSummaryCalculator.money(explicit)
        val components = VatSummaryCalculator.incomeComponents(income)
        val componentBase = components.taxable.fold(ZERO) { acc, value -> acc.add(value.base) }
        if (componentBase.signum() > 0) return componentBase
        return VatSummaryCalculator.money(income.monto)
    }

    /** Misma retención que el resumen de IVA: 303 y 130 no pueden divergir. */
    private fun withholdingOf(income: Income): BigDecimal =
        VatSummaryCalculator.incomeComponents(income).withholding

    /**
     * Gasto computable del 130: base afectada al porcentaje de IRPF más el IVA no deducible.
     * Devuelve null si no hay base ni cuota y el tratamiento es UNKNOWN (no se adivina un 21 %).
     */
    private fun expenseOf(invoice: Invoice): BigDecimal? {
        val components = VatSummaryCalculator.invoiceComponents(invoice).taxable
        val componentBase = components.fold(ZERO) { acc, value -> acc.add(value.base) }
        val componentQuota = components.fold(ZERO) { acc, value -> acc.add(value.quota) }
        val explicitBase = invoice.baseImponible?.takeIf { it > 0.0 }?.let(VatSummaryCalculator::money)
            ?: invoice.evidence?.document?.taxBase?.takeIf { it > 0.0 }?.let(VatSummaryCalculator::money)
        val explicitQuota = invoice.cuotaIva?.let(VatSummaryCalculator::money)
            ?: invoice.evidence?.document?.vatAmount?.let(VatSummaryCalculator::money)
        val rate = invoice.ivaPercent
        val base = explicitBase
            ?: componentBase.takeIf { it.signum() > 0 }
            ?: when {
                invoice.vatTreatment == TaxTreatment.UNKNOWN -> return null
                rate != null && rate > 0.0 -> VatSummaryCalculator.money(invoice.total / (1.0 + rate / 100.0))
                else -> VatSummaryCalculator.money(invoice.total)
            }
        val quota = explicitQuota
            ?: componentQuota.takeIf { it.signum() > 0 }
            ?: if (rate != null && rate > 0.0) VatSummaryCalculator.money(base.toDouble() * rate / 100.0) else ZERO
        val vatPct = if (invoice.vatDeductible == VatDeductible.YES &&
            invoice.documentKind != InvoiceDocumentKind.TICKET
        ) invoice.vatDeductiblePct.coerceIn(0, 100) else 0
        val nonDeductibleVat = quota.subtract(
            quota.multiply(BigDecimal(vatPct)).divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
        )
        // La parte no deducible del IVA forma parte del gasto, pero solo en la proporción en que
        // el gasto es afecto al IRPF: turismo 0 % → 0; ticket 100 % → base + IVA.
        val irpfPct = BigDecimal(invoice.irpfDeductiblePct.coerceIn(0, 100))
        return base.add(nonDeductibleVat).multiply(irpfPct)
            .divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
    }
}

/**
 * Trimestre en curso según el reloj de Madrid, nunca `max(fecha)`: un documento con fecha futura
 * no puede vaciar el trimestre actual. Las fechas futuras se ignoran con aviso.
 */
/** Los cuatro trimestres del mismo año, cada uno con sus propias entradas manuales. */
internal fun fiscalYearSummaries(
    year: Int,
    invoices: List<Invoice>,
    incomes: List<Income>,
    setup: SpanishFiscalSetup?,
    manualInputsFor: (Int, Int) -> FiscalManualInputs
): List<QuarterFiscalSummary> = (1..4).map { quarter ->
    SpanishFiscalEngine.calculate(year, quarter, invoices, incomes,
        manualInputsFor(year, quarter), setup = setup)
}

internal fun fiscalBookSummary(
    invoices: List<Invoice>,
    incomes: List<Income>,
    manual: FiscalManualInputs?,
    setup: SpanishFiscalSetup?,
    now: Long = System.currentTimeMillis(),
    /** Fuente por (año, trimestre); permite cargar las entradas del trimestre en curso. */
    manualInputsFor: ((Int, Int) -> FiscalManualInputs)? = null
): QuarterFiscalSummary {
    val madrid = TimeZone.getTimeZone("Europe/Madrid")
    val period = VatPeriodCalculator.quarterOf(now, madrid)
    val quarter = period.quarter ?: 1
    val current = SpanishFiscalEngine.calculate(
        period.year, quarter, invoices, incomes,
        manual ?: manualInputsFor?.invoke(period.year, quarter)
            ?: FiscalManualInputs(period.year, quarter), setup = setup
    )
    val future = (invoices.map { it.fecha } + incomes.map { it.fecha }).count { it > now }
    return if (future == 0) current else current.copy(
        warnings = current.warnings + "$future documentos con fecha futura ignorados en el trimestre en curso."
    )
}
