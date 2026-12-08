package com.gastos.domain.onboarding

/**
 * Feature flag para el plan opcional "IA Incluida" (suscripción mensual/anual con cuota).
 * Fase B: activo; los productos/planes se consultan en Play y si faltan, el botón queda deshabilitado.
 */
interface AiIncludedFeatureFlag {
    val isEnabled: Boolean
}

object DefaultAiIncludedFeatureFlag : AiIncludedFeatureFlag {
    override val isEnabled: Boolean = true
}
