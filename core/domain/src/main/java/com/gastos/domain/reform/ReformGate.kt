package com.gastos.domain.reform

/**
 * Puerta única de la reforma 2.0: solo España. Fuera de ES se mantiene el tema,
 * la navegación y los textos actuales. El override de depuración lo usa QA.
 */
object ReformGate {
    const val SPAIN = "ES"

    /** `null` = decidir por país; true/false = forzar para QA (solo builds debug). */
    @Volatile
    var debugOverride: Boolean? = null

    /**
     * País efectivo: el fiscal elegido por el usuario manda; si no lo eligió,
     * la región del sistema/SIM; y si no hay dato, España para no romper
     * instalaciones existentes.
     */
    fun resolveCountry(
        userCountry: String?,
        systemRegion: String?,
        simCountry: String?
    ): String = sequenceOf(userCountry, systemRegion, simCountry)
        .mapNotNull { it?.trim()?.uppercase()?.takeIf { code -> code.length == 2 } }
        .firstOrNull()
        ?: SPAIN

    fun isEnabled(country: String?): Boolean {
        debugOverride?.let { return it }
        val resolved = country?.trim()?.uppercase()?.takeIf { it.isNotBlank() } ?: SPAIN
        return resolved == SPAIN
    }
}
