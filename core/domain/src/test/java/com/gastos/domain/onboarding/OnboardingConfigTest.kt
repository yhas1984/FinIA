package com.gastos.domain.onboarding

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
}
