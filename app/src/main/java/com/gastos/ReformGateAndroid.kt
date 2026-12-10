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

    @Volatile private var cachedPlayCountry: String? = null
    @Volatile private var playLookupAttempted: Boolean = false

    private fun decide(
        settings: AppSettings,
        billingCountry: String?,
        playResolved: Boolean
    ): CountryResolution.Decided =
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

    fun fromSettings(settings: AppSettings): CountryResolution.Decided? =
        if (settings.defaultCountryChosen) decide(settings, billingCountry = null, playResolved = false) else null

    /** Resolución síncrona cuando ya hay país elegido, override QA o lectura Play en caché de proceso. */
    fun fromKnownSettings(settings: AppSettings): CountryResolution.Decided? {
        fromSettings(settings)?.let { return it }
        if (ReformGate.debugOverrideValue() != null) {
            return decide(settings, billingCountry = null, playResolved = false)
        }
        if (playLookupAttempted) {
            return decide(settings, cachedPlayCountry, playResolved = true)
        }
        return null
    }

    suspend fun resolve(context: Context, settings: AppSettings): CountryResolution.Decided =
        resolve(settings) { PlayCountryProvider.countryCode(context) }

    /**
     * [lookup] es la costura inyectable para tests. Solo se cachea un país no nulo: un null
     * (Billing sin conectar, timeout, sin red…) es un fallo transitorio y un resolve posterior
     * debe reintentar Play en vez de fijar el gate por perfil durante toda la sesión.
     */
    internal suspend fun resolve(
        settings: AppSettings,
        lookup: suspend () -> String?
    ): CountryResolution.Decided {
        fromSettings(settings)?.let { return it }
        if (ReformGate.debugOverrideValue() != null) {
            return decide(settings, billingCountry = null, playResolved = false)
        }
        val billingCountry = if (playLookupAttempted) {
            cachedPlayCountry
        } else {
            lookup().also { country ->
                if (country != null) {
                    cachedPlayCountry = country
                    playLookupAttempted = true
                }
            }
        }
        return decide(settings, billingCountry, playResolved = true)
    }

    internal fun resetCacheForTest() {
        cachedPlayCountry = null
        playLookupAttempted = false
    }
}
