package com.gastos.feature.backup

/**
 * Contenido de la pestaña Trimestres. El bloque fiscal se escribe siempre en español; las cifras
 * salen del mismo [QuarterFiscalSummary] que usan la app, el PDF y el CSV.
 */
internal object TrimestresSheet {
    fun rows(summary: QuarterFiscalSummary): List<List<Any>> {
        val rows = mutableListOf<List<Any>>()
        rows += listOf("KPI", "Periodo", summary.period.label(), "EUR")
        if (summary.supports303) {
            rows += listOf("303", "IVA devengado (27)", summary.v303.outputQuota.toDouble(), "Total cuota devengada")
            rows += listOf("303", "IVA deducible (45)", summary.v303.inputTotal.toDouble(), "Total a deducir")
            summary.v303.inputLines.forEach { line ->
                rows += listOf("303 deducible ${rate(line.rate)} %",
                    "Cuota", line.quota.toDouble(), "Base ${line.base.toPlainString()}")
            }
            summary.v303.lines.forEach { line ->
                rows += listOf("303 ${rate(line.rate)} %",
                    "Base", line.base.toDouble(), "Casilla ${line.baseBox} · tipo ${line.rateBox}")
                rows += listOf("303 ${rate(line.rate)} %",
                    "Cuota", line.quota.toDouble(), "Casilla ${line.quotaBox}")
            }
            rows += listOf("303", "Resultado del régimen general (46)", summary.v303.result46.toDouble(), "27 − 45")
            rows += listOf("303", "Suma de resultados (64)", summary.v303.boxes["64"]?.toDouble() ?: 0.0, "46 + 58 + 76")
            rows += listOf("303", "Cuota resultante (66)", summary.v303.boxes["66"]?.toDouble() ?: 0.0, "64 × 65 %")
            rows += listOf("303", "Compensación pendiente (110)", summary.v303.compensation110.toDouble(), "Manual")
            rows += listOf("303", "Compensación aplicada (78)", summary.v303.applied78.toDouble(), "Tope 46")
            rows += listOf("303", "Pendiente para después (87)", summary.v303.pending87.toDouble(), "110 − 78")
            rows += listOf("303", "Resultado (69)", summary.v303.result69.toDouble(), "66 + 77 − 78 + 68 + 108")
            rows += listOf("303", "Resultado final (71)", summary.v303.result71.toDouble(), "69 − 70 + 109")
            rows += listOf("303", "Operaciones exentas art. 20", summary.v303.exemptBase.toDouble(), "Fuera de 01–09 y 150–152")
            rows += listOf("303", "No sujetas por localización", summary.v303.outOfScopeBase.toDouble(), "Fuera del 27")
        }
        if (summary.supports130) {
            rows += listOf("130", "01 Ingresos de actividad", summary.v130.income01.toDouble(), "Sin IVA, antes de retención")
            rows += listOf("130", "02 Gastos deducibles", summary.v130.expenses02.toDouble(), "Con amortizaciones y difícil justificación")
            rows += listOf("130", "03 Rendimiento neto", summary.v130.net03.toDouble(), "01 − 02")
            rows += listOf("130", "04 (${rate(summary.v130.ratePercent)} %)",
                summary.v130.rate04.toDouble(), "Si 03 > 0")
            rows += listOf("130", "05 Pagos previos", summary.v130.previous05.toDouble(),
                if (summary.period.quarter == 1) "Sin pagos anteriores" else "07 positivas anteriores · corregir en la app")
            rows += listOf("130", "06 Retenciones", summary.v130.withholdings06.toDouble(), "Actividad")
            rows += listOf("130", "07 Resultado previo", summary.v130.result07.toDouble(), "04 − 05 − 06")
            rows += listOf("130", "12 Resultado previo a minorar", summary.v130.box12.toDouble(), "max(07 + 11, 0)")
            rows += listOf("130", "13 Minoración año anterior", summary.v130.minoracion13.toDouble(),
                "Según rendimiento neto declarado")
            rows += listOf("130", "14", summary.v130.box14.toDouble(), "12 − 13")
            rows += listOf("130", "15 Negativos anteriores", summary.v130.previousNegatives15.toDouble(),
                "Solo si 14 > 0; tope 14")
            rows += listOf("130", "16 Vivienda habitual", summary.v130.box16.toDouble(), "0 · solo régimen pre-2013")
            rows += listOf("130", "17", summary.v130.box17.toDouble(), "14 − 15 − 16")
            rows += listOf("130", "18 Complementaria", summary.v130.box18.toDouble(), "0 · sin complementarias")
            rows += listOf("130", "19 Resultado final", summary.v130.result19.toDouble(), "17 − 18")
        }
        summary.parametersNote?.let { rows += listOf("Parámetros", it, "", "") }
        rows += listOf("Nota", "Aviso", "Resumen informativo. No es una autoliquidación, no sustituye a un gestor y FinAI no presenta modelos.",
            "No incluye casilla 18 ni el 390")
        rows += listOf("Notas", "Supuestos", "España peninsular y Baleares, régimen general, estimación directa, EUR y Europe/Madrid.",
            "Actividad no agrícola")
        summary.setupWarning?.let { rows += listOf("Aviso", it, "", "") }
        summary.warnings.filterNot { it == summary.setupWarning }.forEach { warning -> rows += listOf("Aviso", warning, "", "") }
        summary.notIncluded.forEach { item -> rows += listOf("No incluye", item, "", "") }
        return rows
    }

    /**
     * Los cuatro trimestres del año, acumulados. Un documento con fecha futura no puede dejar
     * vacío el trimestre en curso; aquí se ve el año completo aunque aún no haya datos.
     */
    fun yearRows(summaries: List<QuarterFiscalSummary>): List<List<Any>> {
        if (summaries.isEmpty()) return emptyList()
        val rows = mutableListOf<List<Any>>()
        rows += listOf("Año", "303 trimestral · 130 con base acumulada", "", "Parámetros ${summaries.first().period.year}")
        summaries.forEach { summary ->
            val label = summary.period.label()
            if (summary.supports303) {
                rows += listOf("T${summary.period.quarter} 303", "Resultado 69",
                    summary.v303.result69.toDouble(), label)
                rows += listOf("T${summary.period.quarter} 303", "Resultado 71",
                    summary.v303.result71.toDouble(), "Final")
            }
            if (summary.supports130) {
                rows += listOf("T${summary.period.quarter} 130", "07 Resultado previo",
                    summary.v130.result07.toDouble(), label)
                rows += listOf("T${summary.period.quarter} 130", "19 Resultado final",
                    summary.v130.result19.toDouble(), "17 − 18")
            }
        }
        return rows
    }

    private fun rate(value: java.math.BigDecimal): String =
        value.stripTrailingZeros().toPlainString()
}
