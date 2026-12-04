package com.gastos.domain.onboarding

/**
 * Valores por defecto del onboarding/cuenta (spec v4.1, plan de fases y decisión del usuario
 * del 4-dic-2026: uso gratuito sin cuenta; cuenta obligatoria solo para Premium).
 *
 * Único punto de configuración para cambiar el comportamiento sin tocar pantallas.
 */
object OnboardingConfig {

    /** El uso gratuito vuelve a ser sin cuenta: no se pide cuenta al arrancar ni al registrar. */
    const val ACCOUNT_REQUIRED_FOR_FREE_USE: Boolean = false

    /** Premium sí exigirá cuenta cuando exista auth real (Fase B). */
    const val ACCOUNT_REQUIRED_FOR_PREMIUM: Boolean = true

    /**
     * Interruptor de aplicación del gate de Premium. Se pondrá a `true` en Fase B, cuando
     * Google y correo/contraseña funcionen. Mientras sea `false`, comprar/activar Pro no pide
     * cuenta y nadie se queda atrapado en una pantalla de registro que aún no existe.
     */
    const val PREMIUM_ACCOUNT_ENFORCEMENT_ACTIVE: Boolean = false

    /**
     * Fase A: la UI del flujo Pro es estática. Mientras sea `true` no existe ningún camino
     * que lance Play Billing (compra o restauración real); solo se muestran estados.
     */
    const val STATIC_PRO_FLOW: Boolean = true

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

    /** Pasos de la compra/activación de Premium; el registro solo se exige en Fase B. */
    enum class PremiumStep { PURCHASE, REGISTER, ACTIVATE }

    /**
     * Gate único de Premium. En Fase A ([enforcementActive] = false) comprar y activar no piden
     * cuenta; en Fase B, con Premium pero sin sesión, devuelve [PremiumStep.REGISTER].
     */
    fun premiumNextStep(
        hasPremium: Boolean,
        hasAccount: Boolean,
        accountRequiredForPremium: Boolean = ACCOUNT_REQUIRED_FOR_PREMIUM,
        enforcementActive: Boolean = PREMIUM_ACCOUNT_ENFORCEMENT_ACTIVE
    ): PremiumStep = when {
        // La cuenta se pide antes de comprar o activar cuando el gate está activo:
        // si no, la rama de compra se comería el paso REGISTER.
        accountRequiredForPremium && enforcementActive && !hasAccount -> PremiumStep.REGISTER
        !hasPremium -> PremiumStep.PURCHASE
        else -> PremiumStep.ACTIVATE
    }

    /** ¿Hay que pedir cuenta antes de comprar/activar Pro ahora mismo? (Fase A: no). */
    fun requiresAccountForPremium(): Boolean =
        ACCOUNT_REQUIRED_FOR_PREMIUM && PREMIUM_ACCOUNT_ENFORCEMENT_ACTIVE
}
