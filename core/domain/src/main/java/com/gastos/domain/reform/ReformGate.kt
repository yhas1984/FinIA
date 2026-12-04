package com.gastos.domain.reform

/** Estado de la puerta de país: solo ES entra en la reforma 2.0. */
enum class ReformCountryState { ES, NO_ES, UNKNOWN }

/**
 * Puerta única de la reforma 2.0. Sin GPS ni IP: país fiscal declarado o
 * `BillingConfig.countryCode` de Play; si no hay dato, se pregunta.
 */
object ReformGate {
    const val SPAIN = "ES"

    /** `null` = decidir por país; true/false = forzar para QA (solo builds debug). */
    @Volatile
    var debugOverride: Boolean? = null

    fun stateFor(
        userCountry: String?,
        userChosen: Boolean,
        billingCountry: String?
    ): ReformCountryState {
        debugOverride?.let { return if (it) ReformCountryState.ES else ReformCountryState.NO_ES }
        if (userChosen) return stateForCountry(userCountry)
        if (!billingCountry.isNullOrBlank()) return stateForCountry(billingCountry)
        return ReformCountryState.UNKNOWN
    }

    fun stateForCountry(country: String?): ReformCountryState {
        val code = country?.trim()?.uppercase()
        return if (code == SPAIN) ReformCountryState.ES else ReformCountryState.NO_ES
    }

    fun isEnabled(state: ReformCountryState): Boolean = state == ReformCountryState.ES

    /** Un backup antiguo sin el flag no cuenta como país elegido. */
    fun stateAfterRestore(
        restoredCountry: String?,
        restoredChosen: Boolean?,
        billingCountry: String?
    ): ReformCountryState = stateFor(
        userCountry = restoredCountry.takeIf { restoredChosen == true },
        userChosen = restoredChosen == true,
        billingCountry = billingCountry
    )
}
