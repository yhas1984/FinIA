package com.gastos.domain.onboarding

import com.gastos.domain.attribution.FinKitCampaign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiJustInTimePolicyTest {

    @Test
    fun `never blocks startup for missing Gemini API key`() {
        assertFalse(GeminiJustInTimePolicy.shouldBlockStartupForApiKey(hasApiKey = false))
        assertFalse(GeminiJustInTimePolicy.shouldBlockStartupForApiKey(hasApiKey = true))
    }

    @Test
    fun `allows immediate manual offline entry without API key`() {
        val decision = GeminiJustInTimePolicy.decide(hasApiKey = false, userRequestedAiAction = false)
        assertEquals(GeminiJustInTimeDecision.ProceedOffline, decision)
        assertEquals(AiEntryCapability.MANUAL_OFFLINE_READY, GeminiJustInTimePolicy.resolveCapability(false))
    }

    @Test
    fun `prompts just in time only when user requests AI action without key`() {
        val decision = GeminiJustInTimePolicy.decide(hasApiKey = false, userRequestedAiAction = true)
        assertEquals(GeminiJustInTimeDecision.PromptJustInTime, decision)
    }

    @Test
    fun `proceeds directly with AI when BYOK key is configured`() {
        val decision = GeminiJustInTimePolicy.decide(hasApiKey = true, userRequestedAiAction = true)
        assertEquals(GeminiJustInTimeDecision.ProceedWithAi, decision)
        assertEquals(AiEntryCapability.BYOK_CONFIGURED, GeminiJustInTimePolicy.resolveCapability(true))
    }

    @Test
    fun `maps FinKit campaigns to contextual onboarding hints`() {
        val ivaHint = GeminiJustInTimePolicy.onboardingHintFor(FinKitCampaign.IVA)
        assertTrue(ivaHint.suggestAutonomoProfile)
        assertEquals(OnboardingPrimaryAction.MANUAL_INVOICE_WITH_VAT, ivaHint.primaryAction)

        val irpfHint = GeminiJustInTimePolicy.onboardingHintFor(FinKitCampaign.IRPF_AUTONOMOS)
        assertTrue(irpfHint.suggestAutonomoProfile)
        assertEquals(OnboardingPrimaryAction.MANUAL_DEDUCTIBLE_EXPENSE, irpfHint.primaryAction)

        val homeHint = GeminiJustInTimePolicy.onboardingHintFor(FinKitCampaign.HOME)
        assertFalse(homeHint.suggestAutonomoProfile)
        assertEquals(OnboardingPrimaryAction.MANUAL_EXPENSE_OR_INCOME, homeHint.primaryAction)
    }
}
