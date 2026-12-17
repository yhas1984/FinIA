package com.gastos.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context

/** Resultado de pedir al lanzador que ancle el widget 2×1 «Escanear documento». */
enum class WidgetPinOutcome {
    /** El lanzador aceptó la petición y mostrará su diálogo de confirmación. */
    REQUESTED,
    /** El lanzador no admite anclaje directo (requestPinAppWidget no soportado). */
    UNSUPPORTED,
    /** El lanzador dijo admitirlo pero rechazó o falló la petición. */
    FAILED
}

internal fun widgetPinOutcome(supported: Boolean, requested: Boolean): WidgetPinOutcome = when {
    !supported -> WidgetPinOutcome.UNSUPPORTED
    requested -> WidgetPinOutcome.REQUESTED
    else -> WidgetPinOutcome.FAILED
}

internal object WidgetPin {
    private fun manager(context: Context): AppWidgetManager? =
        runCatching { AppWidgetManager.getInstance(context) }.getOrNull()

    /** true solo si el lanzador admite anclar widgets con requestPinAppWidget. */
    fun isSupported(context: Context): Boolean {
        val manager = manager(context) ?: return false
        return runCatching { manager.isRequestPinAppWidgetSupported() }.getOrDefault(false)
    }

    /**
     * Pide anclar el widget 2×1. Debe llamarse con la app en primer plano (minSdk 26 cumple el
     * requisito de API de requestPinAppWidget). Nunca lanza: los fallos se traducen en un resultado
     * para ofrecer la alternativa manual.
     */
    fun request2x1(context: Context): WidgetPinOutcome {
        val manager = manager(context) ?: return WidgetPinOutcome.FAILED
        val supported = runCatching { manager.isRequestPinAppWidgetSupported() }.getOrDefault(false)
        if (!supported) return widgetPinOutcome(supported = false, requested = false)
        val provider = ComponentName(context, QuickScanWidgetProvider::class.java)
        val requested = runCatching { manager.requestPinAppWidget(provider, null, null) }.getOrDefault(false)
        return widgetPinOutcome(supported = true, requested = requested)
    }
}
