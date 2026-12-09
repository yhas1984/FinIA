package com.gastos

import com.gastos.ui.welcome.AiModeChoice
import com.gastos.ui.welcome.postOnboardingRouteFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiModeChoiceRouteTest {

    @Test
    fun `finAI service opens the focused subscription screen`() {
        assertEquals("premium?focus=ai", postOnboardingRouteFor(AiModeChoice.FINAI_SERVICE))
    }

    @Test
    fun `own google account opens the gemini settings page`() {
        assertEquals("settings/GEMINI", postOnboardingRouteFor(AiModeChoice.OWN_GOOGLE_AI))
    }

    @Test
    fun `manual stays on the dashboard without an extra route`() {
        assertNull(postOnboardingRouteFor(AiModeChoice.MANUAL))
    }

    @Test
    fun `premium focus argument is recognised only for ai`() {
        assertTrue(premiumFocusAiIncluded("ai"))
        assertTrue(premiumFocusAiIncluded("AI"))
        assertFalse(premiumFocusAiIncluded("pro"))
        assertFalse(premiumFocusAiIncluded(null))
        assertFalse(premiumFocusAiIncluded(""))
    }
}
