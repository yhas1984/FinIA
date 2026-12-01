package com.gastos.domain.onboarding

import com.gastos.domain.attribution.FinKitCampaign

enum class AiEntryCapability {
    MANUAL_OFFLINE_READY,
    JUST_IN_TIME_GEMINI_SETUP,
    BYOK_CONFIGURED
}

sealed interface GeminiJustInTimeDecision {
    data object ProceedOffline : GeminiJustInTimeDecision
    data object PromptJustInTime : GeminiJustInTimeDecision
    data object ProceedWithAi : GeminiJustInTimeDecision
}

enum class OnboardingPrimaryAction {
    MANUAL_EXPENSE_OR_INCOME,
    MANUAL_INVOICE_WITH_VAT,
    MANUAL_DEDUCTIBLE_EXPENSE
}

data class OnboardingContextHint(
    val campaign: FinKitCampaign,
    val suggestAutonomoProfile: Boolean,
    val primaryAction: OnboardingPrimaryAction
)

/**
 * Regla de entrada sin fricción:
 * - El arranque y el primer registro manual offline (<30 s) NUNCA se bloquean por falta de API key.
 * - La configuración de Gemini (BYOK) se solicita solo *just-in-time* cuando el usuario pulsa una
 *   función de IA (escanear ticket/PDF, voz o chat) y aún no tiene clave guardada.
 */
object GeminiJustInTimePolicy {

    fun shouldBlockStartupForApiKey(hasApiKey: Boolean): Boolean = false

    fun resolveCapability(hasApiKey: Boolean): AiEntryCapability =
        if (hasApiKey) AiEntryCapability.BYOK_CONFIGURED
        else AiEntryCapability.MANUAL_OFFLINE_READY

    fun decide(hasApiKey: Boolean, userRequestedAiAction: Boolean): GeminiJustInTimeDecision = when {
        hasApiKey -> GeminiJustInTimeDecision.ProceedWithAi
        userRequestedAiAction -> GeminiJustInTimeDecision.PromptJustInTime
        else -> GeminiJustInTimeDecision.ProceedOffline
    }

    fun onboardingHintFor(campaign: FinKitCampaign?): OnboardingContextHint {
        val resolved = campaign ?: FinKitCampaign.UNKNOWN
        val primaryAction = when (resolved) {
            FinKitCampaign.IVA -> OnboardingPrimaryAction.MANUAL_INVOICE_WITH_VAT
            FinKitCampaign.IRPF_AUTONOMOS -> OnboardingPrimaryAction.MANUAL_DEDUCTIBLE_EXPENSE
            else -> OnboardingPrimaryAction.MANUAL_EXPENSE_OR_INCOME
        }
        return OnboardingContextHint(
            campaign = resolved,
            suggestAutonomoProfile = resolved.isAutonomoCalculator,
            primaryAction = primaryAction
        )
    }
}
