package com.gastos.feature.backup

/** Notas de supuestos y exclusiones de la pestaña fiscal. Solo se crea en ES_AUTONOMO. */
internal object NotasSheet {
    fun rows(summary: QuarterFiscalSummary): List<List<Any>> = buildList {
        add(listOf("Supuestos", "España peninsular y Baleares, régimen general, estimación directa, actividades no agrícolas, EUR y Europe/Madrid."))
        add(listOf("Periodo", "${summary.period.label()} · año ${summary.period.year}"))
        if (summary.supports303) {
            add(listOf("303", "27 total devengado − 45 total a deducir = 46. 64 = 46 + 58 + 76; 66 = 64 × 65; 69 = 66 + 77 − 78 + 68 + 108; 71 = 69 − 70 + 109. Sin compensación: 46 = 64 = 66 = 69 = 71."))
            add(listOf("303 · 150–152", "Solo 0 % gravado (p. ej. donativos Ley 49/2002). Las exentas del art. 20 y las no sujetas no van ahí."))
            add(listOf("Compensación 303", "110 pendiente: ${summary.v303.compensation110.toPlainString()} · 78 aplicada: ${summary.v303.applied78.toPlainString()} · 87 pendiente: ${summary.v303.pending87.toPlainString()}"))
        }
        if (summary.supports130) {
            add(listOf("130", "Acumulado desde el 1 de enero. 01–07 es el cálculo; 12–19 cierra la autoliquidación."))
            add(listOf("130 · 05", "Precargada con las 07 positivas de trimestres anteriores (${summary.v130.previous05Automatic.toPlainString()}). Confirma los 130 presentados en la app desde el 2T."))
            add(listOf("130 · 13", "Rendimiento neto de actividades económicas del año anterior, antes de reducciones. Si falta, 0 con aviso."))
            add(listOf("130 · 15", "Solo negativos de la casilla 19 de 130 anteriores no deducidos; se aplica si 14 > 0 y con tope 14."))
            add(listOf("130 · 16/18", "16 = 0 (solo régimen transitorio de vivienda habitual pre-2013). 18 = 0 (no se calculan complementarias)."))
            add(listOf("Pagos previos 130", summary.v130.previous05.toPlainString()))
        }
        add(listOf("Edición", "Edita los datos en Trimestres de la app. Cada sincronización sustituye las columnas gestionadas."))
        add(listOf("Ejercicio", "El filtro de Resumen solo afecta al saldo financiero. Los modelos usan fechas de Madrid y datos en EUR hasta la sincronización."))
        summary.setupWarning?.let { add(listOf("Aviso", it)) }
        summary.parametersNote?.let { add(listOf("Parámetros", it)) }
        add(listOf("Aviso", "Resumen informativo. No es una autoliquidación, no sustituye a un gestor y FinAI no presenta modelos."))
        summary.warnings.filterNot { it == summary.setupWarning }.forEach { add(listOf("Aviso", it)) }
        summary.notIncluded.forEach { add(listOf("No incluye", it)) }
    }
}
