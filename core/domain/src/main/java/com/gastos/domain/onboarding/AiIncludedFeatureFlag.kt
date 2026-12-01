package com.gastos.domain.onboarding

/**
 * Feature flag para el plan opcional "IA Incluida" (suscripción mensual/anual con cuota).
 * Desactivado por defecto en producción hasta que existan el proxy y los productos en Play Console.
 */
interface AiIncludedFeatureFlag {
    val isEnabled: Boolean
}

object DefaultAiIncludedFeatureFlag : AiIncludedFeatureFlag {
    override val isEnabled: Boolean = false
}
