package com.gastos.domain.onboarding

/**
 * Valores por defecto del onboarding/cuenta (spec v4.1, plan de fases y decisión del usuario
 * del 4-dic-2026: registro obligatorio).
 *
 * Único punto de configuración para cambiar el comportamiento sin tocar pantallas.
 * Fase A (UI sin backend) usa estos valores; Fase B (Firebase Auth) los reutiliza tal cual.
 */
object OnboardingConfig {

    /** Siguiente paso del embudo de entrada; lo consume un único punto de decisión. */
    enum class NextStep { PROFILE, REGISTER, HOME }

    /**
     * Decisión de producto: la cuenta será obligatoria cuando exista el registro real.
     * En Fase A no hay auth todavía, así que la puerta permanece preparada pero no activa.
     */
    const val ACCOUNT_REQUIRED: Boolean = true

    /**
     * Interruptor de aplicación del bloqueo. Se pondrá a `true` en Fase B, cuando Google y
     * correo/contraseña funcionen. Mientras sea `false`, nadie puede quedarse atrapado en una
     * pantalla de registro que aún no existe.
     */
    const val ACCOUNT_ENFORCEMENT_ACTIVE: Boolean = false

    /** Los movimientos económicos viven solo en Room; la cuenta guardará perfil y compra. */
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

    /** El bloqueo por cuenta solo se aplica cuando el registro real está disponible (Fase B). */
    fun isAccountGateActive(): Boolean = ACCOUNT_REQUIRED && ACCOUNT_ENFORCEMENT_ACTIVE

    /**
     * Decisión única de entrada a la app. En Fase A ([enforcementActive] = false) el selector
     * entra directamente al Inicio; en Fase B, sin cuenta, devuelve [NextStep.REGISTER].
     * Permite probar el gate sin Compose ni auth real.
     */
    fun nextStep(
        profileSelected: Boolean,
        hasAccount: Boolean,
        accountRequired: Boolean = ACCOUNT_REQUIRED,
        enforcementActive: Boolean = ACCOUNT_ENFORCEMENT_ACTIVE
    ): NextStep = when {
        !profileSelected -> NextStep.PROFILE
        accountRequired && enforcementActive && !hasAccount -> NextStep.REGISTER
        else -> NextStep.HOME
    }
}
