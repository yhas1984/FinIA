package com.gastos.domain.onboarding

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
    fun `defaults keep account required but not enforced during phase A`() {
        assertTrue(OnboardingConfig.ACCOUNT_REQUIRED)
        assertFalse(OnboardingConfig.ACCOUNT_ENFORCEMENT_ACTIVE)
        assertFalse(OnboardingConfig.isAccountGateActive())
        assertTrue(OnboardingConfig.MOVEMENTS_LOCAL_ONLY)
        assertTrue(OnboardingConfig.DELETE_ACCOUNT_INCLUDES_LOCAL_DATA_OPTION)
        assertFalse(OnboardingConfig.DELETE_LOCAL_DATA_CHECKED_BY_DEFAULT)
        assertTrue(OnboardingConfig.GOOGLE_BEFORE_EMAIL)
        assertTrue(OnboardingConfig.NAME_OPTIONAL)
    }

    @Test
    fun `phase A without profile stays on profile step`() {
        assertEquals(
            OnboardingConfig.NextStep.PROFILE,
            OnboardingConfig.nextStep(profileSelected = false, hasAccount = false)
        )
    }

    @Test
    fun `phase A enters home without account because gate is inactive`() {
        assertEquals(
            OnboardingConfig.NextStep.HOME,
            OnboardingConfig.nextStep(profileSelected = true, hasAccount = false)
        )
    }

    @Test
    fun `phase B gate blocks entry without account and allows it with account`() {
        assertEquals(
            OnboardingConfig.NextStep.REGISTER,
            OnboardingConfig.nextStep(
                profileSelected = true,
                hasAccount = false,
                accountRequired = true,
                enforcementActive = true
            )
        )
        assertEquals(
            OnboardingConfig.NextStep.HOME,
            OnboardingConfig.nextStep(
                profileSelected = true,
                hasAccount = true,
                accountRequired = true,
                enforcementActive = true
            )
        )
    }

    @Test
    fun `attribution slug from install referrer drives preselection`() {
        assertTrue(OnboardingConfig.shouldPreselectAutonomo(com.gastos.domain.attribution.FinKitCampaign.IVA.slug))
        assertFalse(OnboardingConfig.shouldPreselectAutonomo(com.gastos.domain.attribution.FinKitCampaign.HIPOTECA.slug))
    }
}
