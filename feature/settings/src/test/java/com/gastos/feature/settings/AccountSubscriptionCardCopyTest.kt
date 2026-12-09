package com.gastos.feature.settings

import com.gastos.domain.account.SubscriptionInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountSubscriptionCardCopyTest {

    private val subscription = SubscriptionInfo(
        productId = "finai_ai_150",
        basePlanId = "mensual",
        estado = "ACTIVA"
    )

    @Test
    fun `status line hides the internal product id`() {
        val line = managedAiStatusLine(subscription, deviceUnlinked = false)
        assertEquals("IA Incluida · ACTIVA", line)
        assertFalse(line.contains("finai_ai_150"))
    }

    @Test
    fun `unlinked status says active on the account but not on this phone`() {
        assertEquals(
            "Activa en tu cuenta · este móvil sin vincular",
            managedAiStatusLine(subscription, deviceUnlinked = true)
        )
    }

    @Test
    fun `missing subscription keeps the neutral line`() {
        assertEquals(
            "Sesión sin suscripción activa",
            managedAiStatusLine(subscription = null, deviceUnlinked = false)
        )
    }

    @Test
    fun `unlinked quota is labelled as remaining account quota`() {
        assertEquals(
            "Cuota restante de tu cuenta: 142\u00A0escaneos · 139\u00A0consultas",
            managedAiQuotaLine(escaneos = 142, consultas = 139, deviceUnlinked = true)
        )
    }

    @Test
    fun `unlinked quota keeps a hard space between number and unit`() {
        val line = managedAiQuotaLine(escaneos = 142, consultas = 139, deviceUnlinked = true)!!
        assertTrue(line.contains("142\u00A0escaneos"))
        assertTrue(line.contains("139\u00A0consultas"))
        assertFalse(line.contains("142 escaneos"))
    }

    @Test
    fun `linked quota keeps the per-phone labels`() {
        assertNull(managedAiQuotaLine(escaneos = 142, consultas = 139, deviceUnlinked = false))
    }

    @Test
    fun `unlinked quota omits a missing counter`() {
        assertEquals(
            "Cuota restante de tu cuenta: 142\u00A0escaneos",
            managedAiQuotaLine(escaneos = 142, consultas = null, deviceUnlinked = true)
        )
        assertNull(managedAiQuotaLine(escaneos = null, consultas = null, deviceUnlinked = true))
    }
}
