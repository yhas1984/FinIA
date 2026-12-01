package com.gastos.ui.welcome

import com.gastos.domain.attribution.FinKitCampaign
import org.junit.Assert.assertEquals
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
}
