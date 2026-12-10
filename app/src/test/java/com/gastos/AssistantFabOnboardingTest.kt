package com.gastos

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantFabOnboardingTest {

    @Test
    fun `first time notice appears only on dashboard in reform theme at 100 percent`() {
        assertTrue(
            shouldShowAssistantFabOnboarding(
                reformEnabled = true,
                onDashboard = true,
                fontScale = 1f,
                seen = false
            )
        )
    }

    @Test
    fun `notice is hidden when the assistant row is visible at 1_3x`() {
        assertFalse(
            shouldShowAssistantFabOnboarding(
                reformEnabled = true,
                onDashboard = true,
                fontScale = 1.3f,
                seen = false
            )
        )
    }

    @Test
    fun `notice never appears in legacy or after being dismissed`() {
        assertFalse(
            shouldShowAssistantFabOnboarding(
                reformEnabled = false,
                onDashboard = true,
                fontScale = 1f,
                seen = false
            )
        )
        assertFalse(
            shouldShowAssistantFabOnboarding(
                reformEnabled = true,
                onDashboard = true,
                fontScale = 1f,
                seen = true
            )
        )
        assertFalse(
            shouldShowAssistantFabOnboarding(
                reformEnabled = true,
                onDashboard = false,
                fontScale = 1f,
                seen = false
            )
        )
    }
}
