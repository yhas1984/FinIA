package com.gastos.feature.backup

/**
 * Contenido de la pestaña Trimestres. El bloque fiscal se escribe siempre en español; las cifras
 * salen del mismo [QuarterFiscalSummary] que usan la app, el PDF y el CSV.
 */
internal object TrimestresSheet {
    fun rows(summary: QuarterFiscalSummary): List<List<Any>> {
        val rows = mutableListOf<List<Any>>()
        rows += listOf("KPI", "Periodo", summary.period.label(), "EUR")
        rows += listOf("303", "IVA devengado", summary.v303.outputQuota.toDouble(), "Casilla 27")
        rows += listOf("303", "IVA deducible", summary.v303.inputTotal.toDouble(), "Casilla 45")
        summary.v303.inputLines.forEach { line ->
            rows += listOf("303 deducible ${line.rate.stripTrailingZeros().toPlainString()} %",
                "Cuota", line.quota.toDouble(), "Base ${line.base.toPlainString()}")
        }
        rows += listOf("303", "Resultado 46", summary.v303.result46.toDouble(), "27 − 45")
        rows += listOf("303", "Compensación 110", summary.v303.compensation110.toDouble(), "Manual")
        rows += listOf("303", "Resultado 69", summary.v303.result69.toDouble(), "46 − 78")
        rows += listOf("303", "Operaciones exentas", summary.v303.exemptBase.toDouble(), "Fuera del 27")
        rows += listOf("303", "No sujetas", summary.v303.outOfScopeBase.toDouble(), "Fuera del 27")
        rows += listOf("303", "Recargo 150–152",
            summary.v303.recargo150.add(summary.v303.recargo151).add(summary.v303.recargo152).toDouble(),
            "No incluye recargo")
        summary.v303.lines.forEach { line ->
            rows += listOf("303 ${line.rate.stripTrailingZeros().toPlainString()} %",
                "Base", line.base.toDouble(), "Casilla ${line.baseBox}")
            rows += listOf("303 ${line.rate.stripTrailingZeros().toPlainString()} %",
                "Cuota", line.quota.toDouble(), "Casilla ${line.quotaBox}")
        }
        rows += listOf("130", "01 Ingresos de actividad", summary.v130.income01.toDouble(), "Sin IVA")
        rows += listOf("130", "02 Gastos deducibles", summary.v130.expenses02.toDouble(), "Con amortizaciones y 5 %")
        rows += listOf("130", "03 Rendimiento neto", summary.v130.net03.toDouble(), "01 − 02")
        rows += listOf("130", "04 20 %", summary.v130.rate20_04.toDouble(), "Si 03 > 0")
        rows += listOf("130", "05 Pagos previos", summary.v130.previous05.toDouble(), "Manual")
        rows += listOf("130", "06 Retenciones", summary.v130.withholdings06.toDouble(), "Actividad")
        rows += listOf("130", "07 Resultado previo", summary.v130.result07.toDouble(), "04 − 05 − 06")
        rows += listOf("Nota", "Aviso", "Resumen informativo. No es una autoliquidación, no sustituye a un gestor y FinAI no presenta modelos.",
            "No incluye casillas 13–19")
        rows += listOf("Notas", "Supuestos", "España peninsular y Baleares, régimen general, estimación directa, EUR y Europe/Madrid.",
            "Actividad no agrícola")
        summary.warnings.forEach { warning -> rows += listOf("Aviso", warning, "", "") }
        summary.notIncluded.forEach { item -> rows += listOf("No incluye", item, "", "") }
        return rows
    }
}
