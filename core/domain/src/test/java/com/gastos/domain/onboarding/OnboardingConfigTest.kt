package com.gastos.domain.onboarding

import com.gastos.domain.attribution.FinKitCampaign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingConfigTest {

    @Test
    fun `organic install starts without preselected profile`() {
        assertFalse(OnboardingConfig.shouldPreselectAutonomo(null))
        assertFalse(OnboardingConfig.shouldPreselectAutonomo(""))
        assertFalse(OnboardingConfig.shouldPreselectAutonomo("organic"))
        assertFalse(OnboardingConfig.shouldPreselectAutonomo("black-friday"))
    }

    @Test
    fun `fintech campaign preselects autonomo regardless of case and spaces`() {
        assertTrue(OnboardingConfig.shouldPreselectAutonomo("iva"))
        assertTrue(OnboardingConfig.shouldPreselectAutonomo(" IVA "))
        assertTrue(OnboardingConfig.shouldPreselectAutonomo("finai-iva"))
    }

    @Test
    fun `attribution slug from install referrer drives preselection`() {
        assertTrue(OnboardingConfig.shouldPreselectAutonomo(FinKitCampaign.IVA.slug))
        assertFalse(OnboardingConfig.shouldPreselectAutonomo(FinKitCampaign.HIPOTECA.slug))
    }

    @Test
    fun `free use never requires account and phase A premium gate is inactive`() {
        assertFalse(OnboardingConfig.ACCOUNT_REQUIRED_FOR_FREE_USE)
        assertTrue(OnboardingConfig.STATIC_PRO_FLOW)
        assertTrue(OnboardingConfig.ACCOUNT_REQUIRED_FOR_PREMIUM)
        assertFalse(OnboardingConfig.PREMIUM_ACCOUNT_ENFORCEMENT_ACTIVE)
        assertFalse(OnboardingConfig.requiresAccountForPremium())
        assertTrue(OnboardingConfig.MOVEMENTS_LOCAL_ONLY)
        assertTrue(OnboardingConfig.DELETE_ACCOUNT_INCLUDES_LOCAL_DATA_OPTION)
        assertFalse(OnboardingConfig.DELETE_LOCAL_DATA_CHECKED_BY_DEFAULT)
        assertTrue(OnboardingConfig.GOOGLE_BEFORE_EMAIL)
        assertTrue(OnboardingConfig.NAME_OPTIONAL)
    }

    @Test
    fun `phase A premium steps do not ask for an account`() {
        assertEquals(
            OnboardingConfig.PremiumStep.PURCHASE,
            OnboardingConfig.premiumNextStep(hasPremium = false, hasAccount = false)
        )
        assertEquals(
            OnboardingConfig.PremiumStep.ACTIVATE,
            OnboardingConfig.premiumNextStep(hasPremium = true, hasAccount = false)
        )
    }

    @Test
    fun `phase B premium gate asks for account only when buying or activating premium`() {
        assertEquals(
            OnboardingConfig.PremiumStep.REGISTER,
            OnboardingConfig.premiumNextStep(
                hasPremium = false,
                hasAccount = false,
                accountRequiredForPremium = true,
                enforcementActive = true
            )
        )
        assertEquals(
            OnboardingConfig.PremiumStep.PURCHASE,
            OnboardingConfig.premiumNextStep(
                hasPremium = false,
                hasAccount = true,
                accountRequiredForPremium = true,
                enforcementActive = true
            )
        )
        assertEquals(
            OnboardingConfig.PremiumStep.REGISTER,
            OnboardingConfig.premiumNextStep(
                hasPremium = true,
                hasAccount = false,
                accountRequiredForPremium = true,
                enforcementActive = true
            )
        )
        assertEquals(
            OnboardingConfig.PremiumStep.ACTIVATE,
            OnboardingConfig.premiumNextStep(
                hasPremium = true,
                hasAccount = true,
                accountRequiredForPremium = true,
                enforcementActive = true
            )
        )
    }
}
