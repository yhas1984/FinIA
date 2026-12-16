package com.gastos.widget

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

/**
 * Locale del host para las etiquetas del widget. La app fuerza español en su contexto, pero el
 * launcher muestra el sistema en la locale del sistema. Se mide y se muestran siempre las mismas
 * etiquetas resueltas con esta locale.
 */
internal fun resolveWidgetLocale(systemLocales: List<Locale>, defaultLocale: Locale): Locale =
    systemLocales.firstOrNull { it.language.isNotBlank() } ?: defaultLocale

internal object WidgetScanLocale {
    fun hostLocale(): Locale {
        val locales = Resources.getSystem().configuration.locales
        val list = (0 until locales.size()).map { locales[it] }
        return resolveWidgetLocale(list, Locale.getDefault())
    }

    fun localizedContext(context: Context, locale: Locale): Context {
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        return context.createConfigurationContext(config)
    }
}
