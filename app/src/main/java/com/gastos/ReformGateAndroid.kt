package com.gastos

import android.content.Context
import com.gastos.domain.reform.ReformCountryState
import com.gastos.domain.reform.ReformGate
import com.gastos.feature.settings.AppSettings

sealed interface CountryResolution {
    data object Resolving : CountryResolution
    data class Decided(
        val state: ReformCountryState,
        val playCountry: String? = null,
        val playResolved: Boolean = false
    ) : CountryResolution
}

/**
 * Resolución silenciosa sin preguntas: país fiscal elegido > Play > perfil.
 * Si Play falla o no da país, decide el perfil (Autónomo 2.0, Particular legacy).
 */
object ReformGateAndroid {

    private fun decide(
        settings: AppSettings,
        billingCountry: String?,
        playResolved: Boolean
    ): CountryResolution =
        CountryResolution.Decided(
            ReformGate.stateFor(
                userCountry = settings.defaultCountry.takeIf { settings.defaultCountryChosen },
                userChosen = settings.defaultCountryChosen,
                billingCountry = billingCountry,
                profile = settings.userProfileMode
            ),
            playCountry = billingCountry,
            playResolved = playResolved
        )

    fun fromSettings(settings: AppSettings): CountryResolution? =
        if (settings.defaultCountryChosen) decide(settings, billingCountry = null, playResolved = false) else null

    suspend fun resolve(context: Context, settings: AppSettings): CountryResolution {
        fromSettings(settings)?.let { return it }
        if (ReformGate.debugOverrideValue() != null) {
            return decide(settings, billingCountry = null, playResolved = false)
        }
        val billingCountry = PlayCountryProvider.countryCode(context)
        return decide(settings, billingCountry, playResolved = true)
    }
}
