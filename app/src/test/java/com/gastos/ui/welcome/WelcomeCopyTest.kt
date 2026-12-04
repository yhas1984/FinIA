package com.gastos.ui.welcome

import com.gastos.domain.attribution.FinKitCampaign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WelcomeCopyTest {

    @Test
    fun `welcomeCopyFor returns expected campaign headlines and fallback`() {
        assertTrue(welcomeCopyFor(FinKitCampaign.IVA).title.contains("IVA"))
        assertTrue(welcomeCopyFor(FinKitCampaign.CUOTA_AUTONOMOS).title.contains("cuota"))
        assertTrue(welcomeCopyFor(FinKitCampaign.CUANTO_ME_QUEDA).title.contains("calculadora"))
        assertTrue(welcomeCopyFor(FinKitCampaign.IRPF_AUTONOMOS).title.contains("130"))
        assertTrue(welcomeCopyFor(FinKitCampaign.IRPF).title.contains("130"))
        assertEquals(
            "Gastos, IVA e IRPF en tu móvil.",
            welcomeCopyFor(FinKitCampaign.UNKNOWN).title
        )
        assertEquals(
            welcomeCopyFor(FinKitCampaign.HOME).title,
            welcomeCopyFor(null).title
        )
    }

    @Test
    fun `particular copy never promises fiscal features even with an IVA campaign`() {
        listOf(FinKitCampaign.IVA, FinKitCampaign.IRPF, null).forEach { campaign ->
            val copy = welcomeCopyFor(campaign, isAutonomo = false)
            val text = copy.title + " " + copy.subtitle + " " + copy.contextLabel
            assertFalse(text.contains("IVA", ignoreCase = true))
            assertFalse(text.contains("IRPF", ignoreCase = true))
            assertFalse(text.contains("gestoría", ignoreCase = true))
            assertFalse(text.contains("exporta", ignoreCase = true))
            assertFalse(text.contains("trimestre", ignoreCase = true))
        }
    }

    @Test
    fun `particular benefits avoid fiscal promises`() {
        val text = welcomeBenefitsFor(isAutonomo = false).joinToString(" ")
        assertFalse(text.contains("IVA", ignoreCase = true))
        assertFalse(text.contains("IRPF", ignoreCase = true))
        assertFalse(text.contains("NIF", ignoreCase = true))
        assertFalse(text.contains("PDF", ignoreCase = true))
        assertFalse(text.contains("exporta", ignoreCase = true))
        assertTrue(welcomeBenefitsFor(isAutonomo = true).any { it.contains("IVA") })
    }

    @Test
    fun `autonomo copy keeps fiscal context for IVA campaign`() {
        assertTrue(welcomeCopyFor(FinKitCampaign.IVA, isAutonomo = true).title.contains("IVA"))
    }
}
