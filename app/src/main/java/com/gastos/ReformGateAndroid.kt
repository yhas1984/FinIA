package com.gastos

import android.content.Context
import com.gastos.domain.reform.ReformCountryState
import com.gastos.domain.reform.ReformGate
import com.gastos.feature.settings.AppSettings

sealed interface CountryResolution {
    data object Resolving : CountryResolution
    data object NeedsGate : CountryResolution
    data class Decided(val state: ReformCountryState, val country: String?) : CountryResolution
}

/**
 * Resuelve el país sin Locale ni SIM: override guardado → BillingConfig de Play
 * → pregunta. Un país desconocido no habilita la reforma.
 */
object ReformGateAndroid {

    fun fromSettings(settings: AppSettings): CountryResolution? =
        if (settings.defaultCountryChosen) {
            CountryResolution.Decided(
                ReformGate.stateFor(settings.defaultCountry, true, null),
                settings.defaultCountry
            )
        } else {
            null
        }

    suspend fun resolve(context: Context, settings: AppSettings): CountryResolution {
        if (settings.defaultCountryChosen) return fromSettings(settings)!!
        ReformGate.debugOverride?.let {
            return CountryResolution.Decided(
                ReformGate.stateFor(null, false, null),
                null
            )
        }
        val billingCountry = PlayCountryProvider.countryCode(context)
        return if (billingCountry.isNullOrBlank()) {
            CountryResolution.NeedsGate
        } else {
            CountryResolution.Decided(ReformGate.stateForCountry(billingCountry), billingCountry)
        }
    }
}
