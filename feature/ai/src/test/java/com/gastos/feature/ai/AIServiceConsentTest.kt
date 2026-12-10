package com.gastos.feature.ai

import android.content.Context
import android.net.Uri
import com.gastos.repository.AiConsentProvider
import com.gastos.repository.CountryFiscalConfigRepository
import com.gastos.repository.CurrencyPreference
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.coVerify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** B1: sin `gemini_consent_v1` ninguna de las 5 entradas construye una petición Gemini. */
class AIServiceConsentTest {

    private class FakeConsent(var accepted: Boolean) : AiConsentProvider {
        override suspend fun hasConsent(): Boolean = accepted
        override suspend fun setConsent(accepted: Boolean) { this.accepted = accepted }
    }

    private fun service(consent: Boolean): Pair<AIService, GeminiRestClient> {
        val client = mockk<GeminiRestClient>(relaxed = true)
        val fiscal = mockk<CountryFiscalConfigRepository>(relaxed = true)
        coEvery { fiscal.getConfigByCountry(any()) } returns null
        val currency = mockk<CurrencyPreference>()
        every { currency.defaultCurrency } returns MutableStateFlow("EUR")
        val ai = AIService(
            context = mockk<Context>(relaxed = true),
            fiscalConfigRepository = fiscal,
            geminiRestClient = client,
            currencyPreference = currency,
            aiConsentProvider = FakeConsent(consent)
        )
        return ai to client
    }

    @Test
    fun `readDocument is blocked without consent and makes no request`() = runBlocking {
        val (ai, client) = service(consent = false)
        ai.configureGemini("test-key-byok", "")
        val result = ai.readDocument(mockk<Uri>())
        assertTrue(result is DocumentReadResult.Failure)
        assertTrue((result as DocumentReadResult.Failure).message.contains("consentimiento", ignoreCase = true) ||
            result.message.contains("Acepta", ignoreCase = true))
        coVerify(exactly = 0) { client.generateContent(any()) }
    }

    @Test
    fun `readDocument without a key or managed session explains how to enable AI`() = runBlocking {
        val client = mockk<GeminiRestClient>(relaxed = true)
        val fiscal = mockk<CountryFiscalConfigRepository>(relaxed = true)
        coEvery { fiscal.getConfigByCountry(any()) } returns null
        val currency = mockk<CurrencyPreference>()
        every { currency.defaultCurrency } returns MutableStateFlow("EUR")
        val context = mockk<Context>(relaxed = true)
        every { context.getString(R.string.ai_no_method_for_documents) } returns
            "Configura tu clave o activa IA Incluida para leer documentos."
        val ai = AIService(
            context = context,
            fiscalConfigRepository = fiscal,
            geminiRestClient = client,
            currencyPreference = currency,
            aiConsentProvider = FakeConsent(false)
        )

        val result = ai.readDocument(mockk<Uri>())

        assertTrue(result is DocumentReadResult.Failure)
        assertTrue((result as DocumentReadResult.Failure).message.contains("Configura tu clave"))
        coVerify(exactly = 0) { client.generateContent(any()) }
    }

    @Test
    fun `processCommand is blocked without consent and makes no request`() = runBlocking {
        val (ai, client) = service(consent = false)
        val result = ai.processCommand("gasté 20 en café")
        assertFalse(result.success)
        coVerify(exactly = 0) { client.generateContent(any()) }
    }

    @Test
    fun `processCommandStreaming is blocked without consent and makes no request`() = runBlocking {
        val (ai, client) = service(consent = false)
        try {
            ai.processCommandStreaming("gasté 20 en café").first()
            fail("Debe bloquear sin consentimiento")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.isNotBlank())
        }
        coVerify(exactly = 0) { client.streamGenerateContent(any()) }
    }

    @Test
    fun `queryData is blocked without consent and makes no request`() = runBlocking {
        val (ai, client) = service(consent = false)
        // Clave BYOK configurada: sin ella queryData salía antes por notConfiguredResult()
        // y el test nunca llegaba a comprobar el gate de consentimiento.
        ai.configureGemini("test-key-byok", "")
        val result = ai.queryData("cuánto gasté")
        assertFalse(result.success)
        coVerify(exactly = 0) { client.generateContent(any()) }
    }

    @Test
    fun `validateApiKey is blocked without consent and makes no request`() = runBlocking {
        val (ai, client) = service(consent = false)
        val result = ai.validateApiKey("AIza-test")
        assertTrue(result is GeminiKeyValidation.Rejected)
        coVerify(exactly = 0) { client.generateContent(any()) }
    }

    @Test
    fun `with consent the gate opens for the same service instance`() = runBlocking {
        val consent = FakeConsent(false)
        val client = mockk<GeminiRestClient>(relaxed = true)
        coEvery { client.generateContent(any()) } returns "{}"
        val fiscal = mockk<CountryFiscalConfigRepository>(relaxed = true)
        coEvery { fiscal.getConfigByCountry(any()) } returns null
        val currency = mockk<CurrencyPreference>()
        every { currency.defaultCurrency } returns MutableStateFlow("EUR")
        val ai = AIService(
            mockk<Context>(relaxed = true), fiscal, client, currency, consent
        )
        assertFalse(ai.processCommand("hola").success)
        consent.setConsent(true)
        ai.configureGemini("AIza-test", "responde breve")
        ai.processCommand("hola")
        coVerify(exactly = 1) { client.generateContent(any()) }
    }
}
