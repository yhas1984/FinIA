package com.gastos.domain.onboarding

/**
 * Valores por defecto del onboarding/cuenta opcional (spec v4.1 y plan de fases).
 *
 * Único punto de configuración para cambiar el comportamiento sin tocar pantallas.
 * Fase A (UI sin backend) usa estos valores; Fase B (Firebase Auth) los reutiliza tal cual.
 */
object OnboardingConfig {

    /** La cuenta es opcional: nunca bloquea el primer uso ni el registro de movimientos. */
    const val ACCOUNT_OPTIONAL: Boolean = true

    /** Los movimientos económicos viven solo en Room; la cuenta guarda perfil y compra. */
    const val MOVEMENTS_LOCAL_ONLY: Boolean = true

    /** Borrar la cuenta incluye un borrado explícito de los datos locales con confirmación. */
    const val DELETE_ACCOUNT_INCLUDES_LOCAL_DATA_OPTION: Boolean = true

    /** Por defecto, la casilla «borrar también los datos locales» va desmarcada. */
    const val DELETE_LOCAL_DATA_CHECKED_BY_DEFAULT: Boolean = false

    /** Orden de acceso: Google primero, correo después. */
    const val GOOGLE_BEFORE_EMAIL: Boolean = true

    /** El nombre del perfil es opcional. */
    const val NAME_OPTIONAL: Boolean = true

    /** `utm_campaign` que preselecciona Autónomo (campaña de FinKit). Provisional. */
    val AUTONOMO_PRESELECT_CAMPAIGNS: Set<String> = setOf("iva", "finai-iva", "finai_iva")

    /** Sin campaña, el selector arranca sin perfil elegido y la CTA deshabilitada. */
    fun shouldPreselectAutonomo(campaign: String?): Boolean {
        val slug = campaign?.trim()?.lowercase() ?: return false
        return slug in AUTONOMO_PRESELECT_CAMPAIGNS
    }
}
