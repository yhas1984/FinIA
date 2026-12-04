package com.gastos.domain.reform

/** Estado de la puerta de país: solo ES entra en la reforma 2.0. */
enum class ReformCountryState { ES, NO_ES, UNKNOWN }

/**
 * Puerta única de la reforma 2.0. Sin GPS ni IP: override guardado (ES/OTHER),
 * país fiscal declarado o `BillingConfig.countryCode` de Play; si no hay dato,
 * se pregunta. Un país desconocido nunca habilita la reforma.
 */
object ReformGate {
    const val SPAIN = "ES"
    const val OTHER = "OTHER"

    /** `null` = decidir por país; true/false = forzar para QA (solo builds debug). */
    @Volatile
    private var debugOverride: Boolean? = null

    /** Devuelve true si cambió. En release ignora cualquier valor y lo deja a null. */
    fun setDebugOverride(value: Boolean?, isDebug: Boolean): Boolean {
        val next = if (isDebug) value else null
        val changed = debugOverride != next
        debugOverride = next
        return changed
    }

    fun debugOverrideValue(): Boolean? = debugOverride

    /**
     * [reformOverride] es la elección explícita del gate (ES/OTHER) y no contamina
     * el país fiscal. Después cuenta el país fiscal elegido y, por último, Play.
     */
    fun stateFor(
        reformOverride: String?,
        userCountry: String?,
        userChosen: Boolean,
        billingCountry: String?
    ): ReformCountryState {
        debugOverride?.let { return if (it) ReformCountryState.ES else ReformCountryState.NO_ES }
        when (reformOverride?.trim()?.uppercase()) {
            SPAIN -> return ReformCountryState.ES
            OTHER -> return ReformCountryState.NO_ES
            null, "" -> Unit
            else -> return stateForCountry(reformOverride)
        }
        if (userChosen) return stateForCountry(userCountry)
        if (!billingCountry.isNullOrBlank()) return stateForCountry(billingCountry)
        return ReformCountryState.UNKNOWN
    }

    fun stateForCountry(country: String?): ReformCountryState {
        val code = country?.trim()?.uppercase()
        return if (code == SPAIN) ReformCountryState.ES else ReformCountryState.NO_ES
    }

    fun isEnabled(state: ReformCountryState): Boolean = state == ReformCountryState.ES

    /**
     * La fila de rescate solo existe en legacy. Con la reforma ya activa (Play ES)
     * no debe mostrarse aunque el estado calculado sin Billing sea UNKNOWN.
     */
    fun shouldShowRescue(
        reformEnabled: Boolean,
        reformOverride: String?,
        userCountry: String?,
        userChosen: Boolean,
        billingCountry: String?
    ): Boolean = !reformEnabled &&
        stateFor(reformOverride, userCountry, userChosen, billingCountry) != ReformCountryState.ES

    /** Un backup antiguo sin el flag no cuenta como país elegido. */
    fun stateAfterRestore(
        restoredCountry: String?,
        restoredChosen: Boolean?,
        restoredOverride: String?,
        billingCountry: String?
    ): ReformCountryState = stateFor(
        reformOverride = restoredOverride,
        userCountry = restoredCountry,
        userChosen = restoredChosen == true,
        billingCountry = billingCountry
    )
}
