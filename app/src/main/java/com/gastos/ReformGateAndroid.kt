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
 * Resuelve el país sin Locale ni SIM: elección del gate → país fiscal elegido →
 * BillingConfig de Play → pregunta. Un país desconocido no habilita la reforma.
 */
object ReformGateAndroid {

    private fun decide(settings: AppSettings, billingCountry: String?): CountryResolution =
        CountryResolution.Decided(
            ReformGate.stateFor(
                reformOverride = settings.reformCountryOverride,
                userCountry = settings.defaultCountry.takeIf { settings.defaultCountryChosen },
                userChosen = settings.defaultCountryChosen,
                billingCountry = billingCountry
            ),
            settings.defaultCountry.takeIf { settings.defaultCountryChosen }
        )

    fun fromSettings(settings: AppSettings): CountryResolution? =
        if (!settings.reformCountryOverride.isNullOrBlank() || settings.defaultCountryChosen) {
            decide(settings, billingCountry = null)
        } else {
            null
        }

    suspend fun resolve(context: Context, settings: AppSettings): CountryResolution {
        fromSettings(settings)?.let { return it }
        ReformGate.debugOverrideValue()?.let {
            return CountryResolution.Decided(
                ReformGate.stateFor(null, null, false, null),
                null
            )
        }
        val billingCountry = PlayCountryProvider.countryCode(context)
        return if (billingCountry.isNullOrBlank()) {
            CountryResolution.NeedsGate
        } else {
            decide(settings, billingCountry)
        }
    }
}
