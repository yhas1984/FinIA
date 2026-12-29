package com.gastos.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import android.util.TypedValue
import android.widget.RemoteViews
import com.gastos.R
import com.gastos.common.scan.QuickScanAction

/**
 * Base de los widgets «Escáner rápido» (2×1 y 4×1): comparten contrato, PendingIntents,
 * listeners y cálculo del cuerpo de texto común. Cada formato aporta su layout y etiquetas.
 */
abstract class BaseQuickScanWidgetProvider : AppWidgetProvider() {

    protected abstract val layoutRes: Int
    protected abstract val widgetSize: WidgetSize
    protected abstract val textLabelIds: List<Int>
    protected abstract val textLabelResIds: List<Int>
    protected abstract val contentDescriptionResIds: List<Int>

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { appWidgetId ->
            val views = buildRemoteViews(context, appWidgetManager.getAppWidgetOptions(appWidgetId))
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onRestored(context: Context, oldWidgetIds: IntArray, newWidgetIds: IntArray) {
        val manager = AppWidgetManager.getInstance(context)
        newWidgetIds.forEach { appWidgetId ->
            val views = buildRemoteViews(context, manager.getAppWidgetOptions(appWidgetId))
            manager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, newOptions))
    }

    fun buildRemoteViews(
        context: Context,
        options: Bundle? = null,
        fontScaleOverride: Float? = null
    ): RemoteViews {
        val views = RemoteViews(context.packageName, layoutRes).apply {
            setOnClickPendingIntent(
                R.id.widget_action_camera,
                WidgetScanContract.pendingIntent(context, QuickScanAction.CAMERA)
            )
            setOnClickPendingIntent(
                R.id.widget_action_document,
                WidgetScanContract.pendingIntent(context, QuickScanAction.DOCUMENT)
            )
        }
        val widthDp = WidgetScanTextSize.widthDp(
            options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0,
            widgetSize
        )
        val heightDp = WidgetScanTextSize.heightDp(
            options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
        )
        // El contexto de la app fuerza español; medir y mostrar con la locale del host evita
        // que en inglés se elija el cuerpo de «Escanear»/«Adjuntar» y se muestre «Scan»/«Attach».
        if (widgetSize == WidgetSize.X2_1) {
            val visibility = if (heightDp < 56f) android.view.View.GONE else android.view.View.VISIBLE
            views.setViewVisibility(R.id.widget_icon_camera, visibility)
            views.setViewVisibility(R.id.widget_icon_document, visibility)
        }
        val hostContext = WidgetScanLocale.localizedContext(context, WidgetScanLocale.hostLocale())
        val labels = textLabelResIds.map(hostContext::getString)
        val descriptions = contentDescriptionResIds.map(hostContext::getString)
        val sizes = WidgetScanTextSize.commonTextSizes(
            size = widgetSize,
            widthDp = widthDp,
            heightDp = heightDp,
            fontScale = currentFontScale(context, fontScaleOverride),
            labels = labels,
            widthDpPerSp = { label -> WidgetScanTextSize.widthDpPerSp(hostContext, label) }
        )
        val actionIds = listOf(R.id.widget_action_camera, R.id.widget_action_document)
        textLabelIds.forEachIndexed { index, id ->
            val sizeSp = if (index == 0) sizes.cameraSp else sizes.documentSp
            views.setTextViewText(id, labels[index])
            views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, sizeSp)
            views.setContentDescription(actionIds[index], descriptions[index])
        }
        return views
    }

    /**
     * Escala de fuente vigente. Lee el ajuste del sistema porque durante
     * `onConfigurationChanged` los recursos o el Configuration recibido pueden ir un ciclo atrás.
     */
    private fun currentFontScale(context: Context, override: Float?): Float {
        val systemScale = runCatching {
            android.provider.Settings.System.getFloat(
                context.contentResolver,
                android.provider.Settings.System.FONT_SCALE
            )
        }.getOrNull()
        return systemScale?.takeIf { it > 0f }
            ?: override?.takeIf { it > 0f }
            ?: context.resources.configuration.fontScale
    }
}

/** Widget 2×1 «Escanear documento»: dos zonas 1:1 con icono sobre etiqueta. */
class QuickScanWidgetProvider : BaseQuickScanWidgetProvider() {
    override val layoutRes: Int = R.layout.widget_escaner_rapido
    override val widgetSize: WidgetSize = WidgetSize.X2_1
    override val textLabelIds: List<Int> = listOf(
        R.id.widget_label_camera,
        R.id.widget_label_document
    )
    override val textLabelResIds: List<Int> = listOf(
        R.string.widget_escaner_camara,
        R.string.widget_escaner_archivo
    )
    override val contentDescriptionResIds: List<Int> = listOf(
        R.string.widget_escaner_cd_camara,
        R.string.widget_escaner_cd_imagen_pdf
    )
}

/** Widgets 4×1 «Escanear documento»: dos acciones en una fila con icono y etiqueta en línea. */
class QuickScanWidget4x1Provider : BaseQuickScanWidgetProvider() {
    override val layoutRes: Int = R.layout.widget_escaner_rapido_4x1
    override val widgetSize: WidgetSize = WidgetSize.X4_1
    override val textLabelIds: List<Int> = listOf(
        R.id.widget_label_camera,
        R.id.widget_label_document
    )
    override val textLabelResIds: List<Int> = listOf(
        R.string.widget_escaner_camara,
        R.string.widget_escaner_archivo
    )
    override val contentDescriptionResIds: List<Int> = listOf(
        R.string.widget_escaner_cd_camara,
        R.string.widget_escaner_cd_imagen_pdf
    )
}

/** Refresca ambos formatos colocados (p. ej. al cambiar fontScale en API antiguas). */
object QuickScanWidgets {
    /** true si el usuario ya tiene colocado el widget «Escanear documento» en 2×1 o 4×1. */
    fun isAnyPlaced(context: Context): Boolean {
        val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return false
        val providers = listOf(
            QuickScanWidgetProvider::class.java,
            QuickScanWidget4x1Provider::class.java
        )
        return providers.any { provider ->
            val component = android.content.ComponentName(context, provider)
            runCatching { manager.getAppWidgetIds(component).isNotEmpty() }.getOrDefault(false)
        }
    }

    fun refreshAll(context: Context, fontScaleOverride: Float? = null) {
        val manager = AppWidgetManager.getInstance(context)
        val providers = listOf<Pair<BaseQuickScanWidgetProvider, android.content.ComponentName>>(
            QuickScanWidgetProvider() to android.content.ComponentName(context, QuickScanWidgetProvider::class.java),
            QuickScanWidget4x1Provider() to android.content.ComponentName(context, QuickScanWidget4x1Provider::class.java)
        )
        providers.forEach { (provider, component) ->
            val ids = manager.getAppWidgetIds(component)
            ids.forEach { appWidgetId ->
                val options = manager.getAppWidgetOptions(appWidgetId)
                manager.updateAppWidget(
                    appWidgetId,
                    provider.buildRemoteViews(context, options, fontScaleOverride)
                )
            }
        }
    }
}
