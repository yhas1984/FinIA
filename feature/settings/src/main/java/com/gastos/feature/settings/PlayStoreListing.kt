package com.gastos.feature.settings

import androidx.core.net.toUri
import android.app.Activity
import android.content.Context
import android.content.Intent

/**
 * Abre la ficha de FinAI en Google Play.
 *
 * Intenta primero la app oficial de Play Store (`market://`) y, si no está instalada o no puede
 * abrirla, cae a la web. Nunca lanza excepciones al usuario: `ActivityNotFoundException`,
 * `SecurityException` o cualquier `RuntimeException` se tragan y se prueba el fallback.
 */
object PlayStoreListing {

    /** Paquete de producción: la ficha pública es la misma desde builds dev. */
    const val PRODUCTION_PACKAGE: String = "com.gastos.ingresos"

    private const val MARKET_URL = "market://details?id="
    private const val WEB_URL = "https://play.google.com/store/apps/details?id="

    fun open(context: Context, packageName: String = PRODUCTION_PACKAGE) {
        val addNewTask = needsNewTask(context)
        openWith(packageName = packageName, addNewTask = addNewTask) { url, newTask ->
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            if (newTask) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    /**
     * `FLAG_ACTIVITY_NEW_TASK` solo hace falta cuando el contexto no es una Activity; añadirlo
     * desde Ajustes abriría Play en otra tarea y dejaría un back stack confuso.
     */
    internal fun needsNewTask(context: Context): Boolean = context !is Activity

    /**
     * Devuelve `true` si alguna de las dos URLs llegó a abrirse. El starter se inyecta para probar
     * los fallos de seguridad sin depender del runtime de Android.
     */
    internal fun openWith(
        packageName: String,
        addNewTask: Boolean,
        start: (url: String, addNewTask: Boolean) -> Unit
    ): Boolean {
        if (tryStart(start, MARKET_URL + packageName, addNewTask)) return true
        return tryStart(start, WEB_URL + packageName, addNewTask)
    }

    private fun tryStart(
        start: (url: String, addNewTask: Boolean) -> Unit,
        url: String,
        addNewTask: Boolean
    ): Boolean = try {
        start(url, addNewTask)
        true
    } catch (_: RuntimeException) {
        false
    }
}
