package com.gastos.feature.ai

import com.gastos.repository.AiConsentProvider

/**
 * Único punto de verdad del gate B1: sin `gemini_consent_v1` no se construye ninguna petición
 * a Gemini. No depende de geolocalización; el aviso se aplica a todos los usuarios.
 */
internal object GeminiConsentGate {
    const val BLOCK_MESSAGE =
        "Acepta primero las condiciones de uso de la IA con tu clave (facturación activa)."

    suspend fun allows(provider: AiConsentProvider): Boolean = provider.hasConsent()
}

internal object AlwaysConsentedProvider : AiConsentProvider {
    override suspend fun hasConsent(): Boolean = true
    override suspend fun setConsent(accepted: Boolean) = Unit
}
