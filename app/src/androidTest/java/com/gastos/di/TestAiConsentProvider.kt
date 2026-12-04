package com.gastos.di

import com.gastos.repository.AiConsentProvider

/** Consentimiento explícito para tests instrumentados con clave real/sintética. */
object TestAiConsentProvider : AiConsentProvider {
    override suspend fun hasConsent(): Boolean = true
    override suspend fun setConsent(accepted: Boolean) = Unit
}
