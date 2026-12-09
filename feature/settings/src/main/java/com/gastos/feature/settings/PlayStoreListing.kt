package com.gastos.feature.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Abre la ficha de FinAI en Google Play.
 *
 * Intenta primero la app oficial de Play Store (`market://`) y, si no está instalada o no puede
 * abrirla, cae a la web. Nunca lanza excepciones al usuario: si tampoco hay navegador, no hace nada.
 */
object PlayStoreListing {

    /** Paquete de producción: la ficha pública es la misma desde builds dev. */
    const val PRODUCTION_PACKAGE: String = "com.gastos.ingresos"

    private const val MARKET_URL = "market://details?id="
    private const val WEB_URL = "https://play.google.com/store/apps/details?id="

    fun open(context: Context, packageName: String = PRODUCTION_PACKAGE) {
        if (openUrl(context, MARKET_URL + packageName)) return
        openUrl(context, WEB_URL + packageName)
    }

    private fun openUrl(context: Context, rawUrl: String): Boolean = try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
