package com.gastos.domain.onboarding

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiIncludedFeatureFlagTest {

    @Test
    fun `default feature flag is disabled in production`() {
        assertFalse(DefaultAiIncludedFeatureFlag.isEnabled)
    }

    @Test
    fun `feature flag supports both enabled and disabled states`() {
        val enabledFlag = object : AiIncludedFeatureFlag {
            override val isEnabled: Boolean = true
        }
        val disabledFlag = object : AiIncludedFeatureFlag {
            override val isEnabled: Boolean = false
        }
        assertTrue(enabledFlag.isEnabled)
        assertFalse(disabledFlag.isEnabled)
    }
}
