package com.gastos.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.gastos.MainActivity
import com.gastos.common.scan.QuickScanAction

/**
 * Contrato explícito entre el widget de inicio y [MainActivity]. Solo se aceptan los dos
 * destinos conocidos; cualquier otra acción o extra se ignora.
 */
object WidgetScanContract {
    const val ACTION_WIDGET_SCAN = "com.gastos.ingresos.action.WIDGET_SCAN"
    const val EXTRA_SCAN_TARGET = "com.gastos.ingresos.extra.WIDGET_SCAN_TARGET"
    const val TARGET_CAMERA = "camera"
    const val TARGET_DOCUMENT = "document"
    const val CLEAN_ACTION = "android.intent.action.MAIN"
    private const val REQUEST_CAMERA = 4101
    private const val REQUEST_DOCUMENT = 4102

    /** Resultado de reconocer una intención del widget y la intención limpia para la Activity. */
    data class ConsumedScan(
        val action: QuickScanAction,
        val nextAction: String = CLEAN_ACTION,
        val nextTarget: String? = null
    )

    fun parse(action: String?, target: String?): QuickScanAction? {
        if (action != ACTION_WIDGET_SCAN) return null
        return when (target) {
            TARGET_CAMERA -> QuickScanAction.CAMERA
            TARGET_DOCUMENT -> QuickScanAction.DOCUMENT
            else -> null
        }
    }

    /**
     * Reconoce la intención del widget y devuelve la versión limpia que debe quedar en la
     * Activity. Cualquier otra acción (incluida ACTION_SEND) devuelve null y no se toca.
     */
    fun consume(action: String?, target: String?): ConsumedScan? {
        val parsed = parse(action, target) ?: return null
        return ConsumedScan(parsed)
    }

    fun targetValue(action: QuickScanAction): String = when (action) {
        QuickScanAction.CAMERA -> TARGET_CAMERA
        QuickScanAction.DOCUMENT -> TARGET_DOCUMENT
    }

    fun intent(context: Context, action: QuickScanAction): Intent =
        Intent(context, MainActivity::class.java).apply {
            this.action = ACTION_WIDGET_SCAN
            putExtra(EXTRA_SCAN_TARGET, targetValue(action))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

    fun pendingIntent(context: Context, action: QuickScanAction): PendingIntent {
        val requestCode = when (action) {
            QuickScanAction.CAMERA -> REQUEST_CAMERA
            QuickScanAction.DOCUMENT -> REQUEST_DOCUMENT
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent(context, action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
