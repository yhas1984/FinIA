package com.gastos.feature.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GeminiKeyGateTest {

    @Test
    fun `gemini key requires billing consent before activation`() {
        assertFalse(canSaveGeminiKey("AIza-test", billingConsent = false))
        assertFalse(canSaveGeminiKey("   ", billingConsent = true))
        assertTrue(canSaveGeminiKey("AIza-test", billingConsent = true))
    }

    @Test
    fun `legal copy never promises a free Gemini quota`() {
        val banned = listOf(
            "plan gratuito suficiente",
            "API gratuita",
            "free plan that is enough",
            "free API",
            "cuota gratuita de Gemini",
            "API gratuita de Gemini",
            "free Gemini API",
            "es gratis en Google AI Studio",
            "for free"
        )
        listOf(
            "src/main/res/values/strings.xml",
            "src/main/res/values-en/strings.xml",
            "../ai/src/main/res/values/strings.xml",
            "../ai/src/main/res/values-en/strings.xml",
            "../chatbot/src/main/res/values/strings.xml",
            "../chatbot/src/main/res/values-en/strings.xml"
        ).forEach { path ->
            val text = File(path).readText()
            banned.forEach { phrase ->
                assertFalse("$path contiene «$phrase»", text.contains(phrase, ignoreCase = true))
            }
        }
    }

    @Test
    fun `billing consent copy is present in both languages`() {
        listOf(
            "src/main/res/values/strings.xml" to "facturación activa",
            "src/main/res/values-en/strings.xml" to "billing enabled"
        ).forEach { (path, phrase) ->
            assertTrue("$path debe incluir el consentimiento", File(path).readText().contains(phrase))
        }
    }
}
