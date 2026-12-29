package com.gastos.domain.reform

import com.gastos.domain.model.UserProfileMode

/** Solo ES entra en la reforma 2.0; no hay estado de "preguntar país". */
enum class ReformCountryState { ES, NO_ES }

/**
 * Puerta única de la reforma 2.0, silenciosa: país fiscal elegido > Play >
 * perfil (Autónomo 2.0, Particular legacy). Sin perfil se asume 2.0 para el
 * onboarding; al elegir perfil se decide. Sin GPS, IP ni preguntas.
 */
object ReformGate {
    const val SPAIN = "ES"

    /** `null` = decidir por país; true/false = forzar para QA (solo builds debug). */
    @Volatile
    private var debugOverride: Boolean? = null

    fun setDebugOverride(value: Boolean?, isDebug: Boolean): Boolean {
        val next = if (isDebug) value else null
        val changed = debugOverride != next
        debugOverride = next
        return changed
    }

    fun debugOverrideValue(): Boolean? = debugOverride

    fun stateFor(
        userCountry: String?,
        userChosen: Boolean,
        billingCountry: String?,
        profile: UserProfileMode?
    ): ReformCountryState {
        debugOverride?.let { return if (it) ReformCountryState.ES else ReformCountryState.NO_ES }
        if (userChosen) return stateForCountry(userCountry)
        if (!billingCountry.isNullOrBlank()) return stateForCountry(billingCountry)
        return when (profile) {
            UserProfileMode.PARTICULAR, UserProfileMode.NEGOCIO -> ReformCountryState.NO_ES
            UserProfileMode.AUTONOMO, null -> ReformCountryState.ES
        }
    }

    fun stateForCountry(country: String?): ReformCountryState {
        val code = country?.trim()?.uppercase()
        return if (code == SPAIN) ReformCountryState.ES else ReformCountryState.NO_ES
    }

    fun isEnabled(state: ReformCountryState): Boolean = state == ReformCountryState.ES
}
