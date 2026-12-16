package com.gastos.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.gastos.R
import com.gastos.common.scan.QuickScanAction

/**
 * Widget 2x1 «Escanear documento»: dos zonas pulsables que abren MainActivity con una
 * intención explícita. Sin actualizaciones periódicas ni datos financieros.
 */
class QuickScanWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = buildRemoteViews(context)
        appWidgetIds.forEach { appWidgetId ->
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onRestored(context: Context, oldWidgetIds: IntArray, newWidgetIds: IntArray) {
        val views = buildRemoteViews(context)
        val manager = AppWidgetManager.getInstance(context)
        newWidgetIds.forEach { appWidgetId ->
            manager.updateAppWidget(appWidgetId, views)
        }
    }

    companion object {
        fun buildRemoteViews(context: Context): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_escaner_rapido).apply {
                setOnClickPendingIntent(
                    R.id.widget_action_camera,
                    WidgetScanContract.pendingIntent(context, QuickScanAction.CAMERA)
                )
                setOnClickPendingIntent(
                    R.id.widget_action_document,
                    WidgetScanContract.pendingIntent(context, QuickScanAction.DOCUMENT)
                )
            }
    }
}
