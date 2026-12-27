package com.gastos.feature.backup

import com.gastos.domain.model.CountryFiscalConfig
import com.gastos.domain.model.TaxPeriodType
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Etiquetas del informe. Se pasan desde recursos para que el motor siga sin depender de Android. */
data class FiscalSummaryLabels(
    val title: String,
    val period: String,
    val country: String,
    val currency: String,
    val outputBlock: String,
    val inputBlock: String,
    val rate: String,
    val base: String,
    val quota: String,
    val documents: String,
    val outputTotal: String,
    val inputTotal: String,
    val result: String,
    val resultToPay: String,
    val resultToOffset: String,
    val resultZero: String,
    val resultZeroWithExcluded: String,
    val irpfWithheld: String,
    val irpfPaid: String,
    val excludedTitle: String,
    val excludedForeignCurrency: String,
    val excludedMissingTaxData: String,
    val excludedMissingRate: String,
    val excludedExempt: String,
    val disclaimer: String,
    val deadline: String,
    val empty: String,
    /** Nombre de la declaración del país, vacío si no está verificado. */
    val declarationName: String = "",
    /** Aviso para países cuyas reglas todavía no están verificadas. */
    val unverifiedCountry: String = ""
)

/** Etiqueta del resultado según el signo y la cobertura: el cero con excluidos no es «sin cuota». */
fun summaryResultLabel(summary: FiscalSummary, labels: FiscalSummaryLabels): String = when (summary.resultKind) {
    VatResultKind.PAYABLE -> labels.resultToPay
    VatResultKind.REFUNDABLE -> labels.resultToOffset
    VatResultKind.ZERO -> if (summary.totalExcluded > 0) labels.resultZeroWithExcluded else labels.resultZero
}

/** Convierte el resumen en líneas de texto (para el PDF) y en filas de CSV. Sin Android. */
object FiscalSummaryText {

    fun money(value: BigDecimal, currency: String): String {
        val symbols = DecimalFormatSymbols.getInstance(Locale.getDefault())
        val format = DecimalFormat("#,##0.00", symbols)
        val unit = if (currency.equals("EUR", ignoreCase = true)) "€" else currency
        return "${format.format(value)} $unit"
    }

    /** Plazo con año, incluido el 4T que se presenta en enero del año siguiente. */
    fun deadline(period: VatPeriod, fiscalConfig: CountryFiscalConfig? = null): String? {
        val hint = period.deadlineHint(fiscalConfig) ?: return null
        val year = when {
            period.type == VatPeriodType.QUARTERLY && period.quarter == 4 -> period.year + 1
            period.type == VatPeriodType.MONTHLY && period.month == 12 -> period.year + 1
            else -> period.year
        }
        return "$hint $year"
    }

    /** Solo el número, con separador local y dos decimales. La moneda va en la cabecera de la columna. */
    fun number(value: BigDecimal): String {
        val symbols = DecimalFormatSymbols.getInstance(Locale.getDefault())
        return DecimalFormat("#,##0.00", symbols).format(value)
    }

    fun rate(value: BigDecimal): String {
        val symbols = DecimalFormatSymbols.getInstance(Locale.getDefault())
        val format = DecimalFormat("#,##0.##", symbols)
        return "${format.format(value)} %"
    }

    fun lines(
        summary: FiscalSummary,
        labels: FiscalSummaryLabels,
        fiscalConfig: CountryFiscalConfig? = null
    ): List<String> {
        val out = mutableListOf<String>()
        out += labels.title
        val period = summary.period.label()
        val deadline = deadline(summary.period, fiscalConfig)
        val head = StringBuilder("${labels.period}: $period")
        if (deadline != null) head.append(" · ${labels.deadline}: $deadline")
        out += head.toString()
        if (summary.countryCode.isNotBlank()) out += "${labels.country}: ${summary.countryCode}"
        out += "${labels.currency}: ${summary.currency}"
        out += ""

        fun block(title: String, block: VatBlock, totalLabel: String) {
            out += title
            if (block.lines.isEmpty()) {
                out += "  ${labels.empty}"
            } else {
                out += "  ${labels.rate} | ${labels.base} | ${labels.quota} | ${labels.documents}"
                block.lines.forEach { line ->
                    out += "  ${rate(line.rate)} | ${money(line.base, summary.currency)} | " +
                        "${money(line.quota, summary.currency)} | ${line.documents}"
                }
            }
            out += "  $totalLabel: ${money(block.base, summary.currency)} · ${money(block.quota, summary.currency)} · ${block.documents}"
            out += ""
        }

        block(summary.taxName + " — " + labels.outputBlock, summary.output, labels.outputTotal)
        block(summary.taxName + " — " + labels.inputBlock, summary.input, labels.inputTotal)

        val resultLabel = summaryResultLabel(summary, labels)
        out += "$resultLabel: ${money(summary.result.abs(), summary.currency)}"
        if (summary.irpfWithheld.signum() != 0) {
            out += "${labels.irpfWithheld}: ${money(summary.irpfWithheld, summary.currency)}"
        }
        if (summary.irpfPaid.signum() != 0) {
            out += "${labels.irpfPaid}: ${money(summary.irpfPaid, summary.currency)}"
        }

        summary.quarter?.let { quarter ->
            out += ""
            if (quarter.supports303) {
                out += "303 estimado — ${quarter.period.label()}"
                quarter.v303.lines.forEach { line ->
                    out += "  ${rate(line.rate)} · ${labels.base} ${money(line.base, quarter.currency)} · " +
                        "${labels.quota} ${money(line.quota, quarter.currency)} · casillas ${line.baseBox}/${line.rateBox}/${line.quotaBox}"
                }
                out += "  Operaciones exentas art. 20: ${money(quarter.v303.exemptBase, quarter.currency)}"
                out += "  No sujetas: ${money(quarter.v303.outOfScopeBase, quarter.currency)}"
                out += "  Total devengado (27): ${money(quarter.v303.outputQuota, quarter.currency)}"
                out += "  Total a deducir (45): ${money(quarter.v303.inputTotal, quarter.currency)}"
                quarter.v303.inputLines.forEach { line ->
                    out += "    Deducible ${rate(line.rate)} · Base ${money(line.base, quarter.currency)} · " +
                        "Cuota ${money(line.quota, quarter.currency)}"
                }
                out += "  Resultado del régimen general (46): ${money(quarter.v303.result46, quarter.currency)}"
                out += "  Suma de resultados (64): ${money(quarter.v303.boxes["64"] ?: java.math.BigDecimal.ZERO, quarter.currency)}"
                out += "  Cuota resultante (66): ${money(quarter.v303.boxes["66"] ?: java.math.BigDecimal.ZERO, quarter.currency)}"
                out += "  Compensación 110/78/87: ${money(quarter.v303.compensation110, quarter.currency)} / " +
                    "${money(quarter.v303.applied78, quarter.currency)} / ${money(quarter.v303.pending87, quarter.currency)}"
                out += "  Resultado 69: ${money(quarter.v303.result69, quarter.currency)}"
                out += "  Resultado final 71: ${money(quarter.v303.result71, quarter.currency)}"
            }
            if (quarter.supports130) {
                out += ""
                out += "130 estimado — acumulado ${quarter.period.label()}"
                out += "  01 Ingresos: ${money(quarter.v130.income01, quarter.currency)}"
                out += "  02 Gastos: ${money(quarter.v130.expenses02, quarter.currency)}"
                out += "  03 Rendimiento: ${money(quarter.v130.net03, quarter.currency)}"
                out += "  04 (${rate(quarter.v130.ratePercent)} %): ${money(quarter.v130.rate04, quarter.currency)}"
                out += "  05 Pagos previos: ${money(quarter.v130.previous05, quarter.currency)} (automático ${money(quarter.v130.previous05Automatic, quarter.currency)})"
                out += "  06 Retenciones: ${money(quarter.v130.withholdings06, quarter.currency)}"
                out += "  07 Resultado previo: ${money(quarter.v130.result07, quarter.currency)}"
                out += "  12: ${money(quarter.v130.box12, quarter.currency)} · 13: ${money(quarter.v130.minoracion13, quarter.currency)} · " +
                    "14: ${money(quarter.v130.box14, quarter.currency)} · 15: ${money(quarter.v130.previousNegatives15, quarter.currency)}"
                out += "  16: ${money(quarter.v130.box16, quarter.currency)} · 17: ${money(quarter.v130.box17, quarter.currency)} · " +
                    "18: ${money(quarter.v130.box18, quarter.currency)} · 19: ${money(quarter.v130.result19, quarter.currency)}"
            }
            quarter.parametersNote?.let { out += it }
            quarter.setupWarning?.let { out += it }
            quarter.warnings.forEach { out += "Aviso: $it" }
            out += "No incluye"
            quarter.notIncluded.forEach { item -> out += "  · $item" }
        }

        if (summary.excluded.isNotEmpty()) {
            out += ""
            out += labels.excludedTitle
            summary.excluded[VatExclusion.FOREIGN_CURRENCY]?.let { out += "  ${labels.excludedForeignCurrency}: $it" }
            summary.excluded[VatExclusion.MISSING_TAX_DATA]?.let { out += "  ${labels.excludedMissingTaxData}: $it" }
            summary.excluded[VatExclusion.MISSING_RATE]?.let { out += "  ${labels.excludedMissingRate}: $it" }
            summary.excluded[VatExclusion.EXEMPT]?.let { out += "  ${labels.excludedExempt}: $it" }
        }

        if (fiscalConfig?.tipoPeriodo == TaxPeriodType.USER_DEFINED) {
            out += ""
            out += labels.unverifiedCountry
        }
        out += ""
        out += labels.disclaimer
        return out
    }

    fun csvRows(
        summary: FiscalSummary,
        labels: FiscalSummaryLabels,
        fiscalConfig: CountryFiscalConfig? = null
    ): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        rows += listOf(labels.title)
        rows += listOf(labels.period, summary.period.label())
        deadline(summary.period, fiscalConfig)?.let { rows += listOf(labels.deadline, it) }
        rows += listOf(labels.country, summary.countryCode)
        rows += listOf(labels.currency, summary.currency)
        rows.add(emptyList())
        rows += listOf("bloque", labels.rate, labels.base, labels.quota, labels.documents)
        summary.output.lines.forEach { line ->
            rows += listOf(labels.outputBlock, line.rate.toPlainString(), line.base.toPlainString(), line.quota.toPlainString(), line.documents.toString())
        }
        rows += listOf(labels.outputBlock, "TOTAL", summary.output.base.toPlainString(), summary.output.quota.toPlainString(), summary.output.documents.toString())
        summary.input.lines.forEach { line ->
            rows += listOf(labels.inputBlock, line.rate.toPlainString(), line.base.toPlainString(), line.quota.toPlainString(), line.documents.toString())
        }
        rows += listOf(labels.inputBlock, "TOTAL", summary.input.base.toPlainString(), summary.input.quota.toPlainString(), summary.input.documents.toString())
        rows.add(emptyList())
        rows += listOf(summaryResultLabel(summary, labels), summary.result.toPlainString())
        rows += listOf(labels.irpfWithheld, summary.irpfWithheld.toPlainString())
        rows += listOf(labels.irpfPaid, summary.irpfPaid.toPlainString())
        summary.quarter?.let { quarter ->
            rows.add(emptyList())
            if (quarter.supports303 || quarter.supports130) rows += listOf("Moneda de los modelos", "EUR")
            if (quarter.supports303) {
                rows += listOf("303 estimado", quarter.period.label())
                quarter.v303.lines.forEach { line ->
                    rows += listOf("303 ${line.baseBox}/${line.quotaBox}", line.rate.toPlainString(),
                        line.base.toPlainString(), line.quota.toPlainString())
                }
                rows += listOf("303 exenta art. 20", "", quarter.v303.exemptBase.toPlainString(), "")
                rows += listOf("303 no sujeta", "", quarter.v303.outOfScopeBase.toPlainString(), "")
                rows += listOf("303 casilla 27", "", quarter.v303.outputQuota.toPlainString(), "")
                rows += listOf("303 casilla 45", "", quarter.v303.inputTotal.toPlainString(), "")
                rows += listOf("303 casilla 46", "", quarter.v303.result46.toPlainString(), "")
                rows += listOf("303 casilla 64", "", (quarter.v303.boxes["64"] ?: java.math.BigDecimal.ZERO).toPlainString(), "")
                rows += listOf("303 casilla 66", "", (quarter.v303.boxes["66"] ?: java.math.BigDecimal.ZERO).toPlainString(), "")
                rows += listOf("303 casilla 110", "", quarter.v303.compensation110.toPlainString(), "")
                rows += listOf("303 casilla 78", "", quarter.v303.applied78.toPlainString(), "")
                rows += listOf("303 casilla 87", "", quarter.v303.pending87.toPlainString(), "")
                rows += listOf("303 casilla 69", "", quarter.v303.result69.toPlainString(), "")
                rows += listOf("303 casilla 71", "", quarter.v303.result71.toPlainString(), "")
            }
            if (quarter.supports130) {
                rows += listOf("130 estimado", quarter.period.label())
                rows += listOf("130 01 ingresos", "", quarter.v130.income01.toPlainString(), "")
                rows += listOf("130 02 gastos", "", quarter.v130.expenses02.toPlainString(), "")
                rows += listOf("130 03 rendimiento", "", quarter.v130.net03.toPlainString(), "")
                rows += listOf("130 04 ${quarter.v130.ratePercent.toPlainString()}%", "", quarter.v130.rate04.toPlainString(), "")
                rows += listOf("130 05 pagos previos", "", quarter.v130.previous05.toPlainString(), "")
                rows += listOf("130 06 retenciones", "", quarter.v130.withholdings06.toPlainString(), "")
                rows += listOf("130 07 resultado", "", quarter.v130.result07.toPlainString(), "")
                rows += listOf("130 12", "", quarter.v130.box12.toPlainString(), "")
                rows += listOf("130 13", "", quarter.v130.minoracion13.toPlainString(), "")
                rows += listOf("130 14", "", quarter.v130.box14.toPlainString(), "")
                rows += listOf("130 15", "", quarter.v130.previousNegatives15.toPlainString(), "")
                rows += listOf("130 16", "", quarter.v130.box16.toPlainString(), "")
                rows += listOf("130 17", "", quarter.v130.box17.toPlainString(), "")
                rows += listOf("130 18", "", quarter.v130.box18.toPlainString(), "")
                rows += listOf("130 19 resultado", "", quarter.v130.result19.toPlainString(), "")
            }
            (listOfNotNull(quarter.setupWarning) + quarter.warnings).distinct().forEach {
                rows += listOf("Aviso", it)
            }
        }
        summary.excluded[VatExclusion.FOREIGN_CURRENCY]?.let { rows += listOf(labels.excludedForeignCurrency, it.toString()) }
        summary.excluded[VatExclusion.MISSING_TAX_DATA]?.let { rows += listOf(labels.excludedMissingTaxData, it.toString()) }
        summary.excluded[VatExclusion.MISSING_RATE]?.let { rows += listOf(labels.excludedMissingRate, it.toString()) }
        summary.excluded[VatExclusion.EXEMPT]?.let { rows += listOf(labels.excludedExempt, it.toString()) }
        rows.add(emptyList())
        rows += listOf(labels.disclaimer)
        return rows
    }
}
