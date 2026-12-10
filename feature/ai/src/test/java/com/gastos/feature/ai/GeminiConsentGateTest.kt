package com.gastos.feature.ai

import com.gastos.repository.AiConsentProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiConsentGateTest {

    private class FakeConsent(var accepted: Boolean) : AiConsentProvider {
        override suspend fun hasConsent(): Boolean = accepted
        override suspend fun setConsent(accepted: Boolean) { this.accepted = accepted }
    }

    @Test
    fun `without consent no request is allowed`() = runBlocking {
        assertFalse(GeminiConsentGate.allows(FakeConsent(false)))
    }

    @Test
    fun `with consent requests are allowed`() = runBlocking {
        assertTrue(GeminiConsentGate.allows(FakeConsent(true)))
    }

    @Test
    fun `withdrawing consent blocks again immediately`() = runBlocking {
        val provider = FakeConsent(true)
        assertTrue(GeminiConsentGate.allows(provider))
        provider.setConsent(false)
        assertFalse(GeminiConsentGate.allows(provider))
    }

    @Test
    fun `consent persists across restarts and withdrawal blocks after reload`() = runBlocking {
        val storage = mutableMapOf<String, Boolean>()
        fun provider() = object : AiConsentProvider {
            override suspend fun hasConsent(): Boolean = storage["gemini_consent_v1"] ?: false
            override suspend fun setConsent(accepted: Boolean) { storage["gemini_consent_v1"] = accepted }
        }
        provider().setConsent(true)
        assertTrue(GeminiConsentGate.allows(provider())) // nuevo proceso lee la bandera guardada
        provider().setConsent(false)
        assertFalse(GeminiConsentGate.allows(provider()))
    }

    @Test
    fun `legacy saved key without consent still asks for consent`() = runBlocking {
        // El gate solo mira la bandera: tener clave guardada de 1.9.13 no equivale a consentir.
        val legacyKeyNoConsent = FakeConsent(false)
        assertFalse(GeminiConsentGate.allows(legacyKeyNoConsent))
    }
}
