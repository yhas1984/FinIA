package com.gastos.repository

/**
 * Consentimiento local para usar IA con la clave propia del usuario (`gemini_consent_v1`).
 * Una clave guardada no implica consentimiento: si se retira, la IA vuelve a bloquearse.
 */
interface AiConsentProvider {
    suspend fun hasConsent(): Boolean
    suspend fun setConsent(accepted: Boolean)
}
