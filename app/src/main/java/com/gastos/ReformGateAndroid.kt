package com.gastos

import android.content.Context
import android.os.LocaleList
import android.telephony.TelephonyManager
import com.gastos.domain.reform.ReformGate
import com.gastos.feature.settings.AppSettings
import java.util.Locale

/** Resuelve el país de la reforma en Android: fiscal elegido > región/SIM > España. */
object ReformGateAndroid {

    fun country(context: Context, settings: AppSettings): String {
        val userCountry = settings.defaultCountry.takeIf { settings.defaultCountryChosen }
        val systemRegion = runCatching {
            LocaleList.getDefault().get(0).country.ifBlank { Locale.getDefault().country }
        }.getOrDefault("")
        val simCountry = runCatching {
            val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            telephony?.simCountryIso?.ifBlank { null }
                ?: telephony?.networkCountryIso?.ifBlank { null }
        }.getOrNull().orEmpty()
        return ReformGate.resolveCountry(userCountry, systemRegion, simCountry)
    }

    fun isReformEnabled(context: Context, settings: AppSettings): Boolean =
        ReformGate.isEnabled(country(context, settings))
}
