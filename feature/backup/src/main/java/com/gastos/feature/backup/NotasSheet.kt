package com.gastos.feature.backup

/** Notas de supuestos y exclusiones de la pestaña fiscal. Solo se crea en ES_AUTONOMO. */
internal object NotasSheet {
    fun rows(summary: QuarterFiscalSummary): List<List<Any>> = buildList {
        add(listOf("Supuestos", "España peninsular y Baleares, régimen general, estimación directa, actividades no agrícolas, EUR y Europe/Madrid."))
        add(listOf("Periodo", "${summary.period.label()} · año ${summary.period.year}"))
        add(listOf("303", "Resultado 46 antes de compensaciones; 69 tras aplicar la compensación manual 110."))
        add(listOf("130", "Casillas 01–07 acumuladas. 07 es resultado previo y no incluye las casillas 13–19."))
        add(listOf("Pagos previos 130", summary.v130.previous05.toPlainString()))
        add(listOf("Compensación 303", summary.v303.compensation110.toPlainString()))
        add(listOf("Aviso", "Resumen informativo. No es una autoliquidación, no sustituye a un gestor y FinAI no presenta modelos."))
        summary.warnings.forEach { add(listOf("Aviso", it)) }
        summary.notIncluded.forEach { add(listOf("No incluye", it)) }
    }
}
