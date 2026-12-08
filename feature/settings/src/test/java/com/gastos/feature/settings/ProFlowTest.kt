package com.gastos.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProFlowTest {

    @Test
    fun `phase B account gate is active for pro actions`() {
        assertTrue(proAccountGateActive())
        ProFlowAction.entries.forEach { action ->
            val mode = proAccountModeFor(action)
            assertTrue(mode != null)
        }
        assertEquals(ProAccountMode.LOGIN, proAccountModeFor(ProFlowAction.RESTORE))
        assertEquals(ProAccountMode.LINK, proAccountModeFor(ProFlowAction.LINK))
        assertEquals(ProAccountMode.REGISTER, proAccountModeFor(ProFlowAction.PURCHASE))
        assertEquals(ProAccountMode.REGISTER, proAccountModeFor(ProFlowAction.SUBSCRIBE))
    }

    @Test
    fun `purchase states have distinct honest copy`() {
        val pending = proPurchaseCopy(ProPurchaseState.PENDING)
        assertEquals("Compra pendiente", pending.title)
        assertTrue(pending.message.contains("restaurar", ignoreCase = true))
        assertEquals("Restaurar compra", pending.secondary)

        val cancelled = proPurchaseCopy(ProPurchaseState.CANCELLED)
        assertEquals("Compra cancelada", cancelled.title)
        assertTrue(cancelled.message.contains("no se te ha cobrado", ignoreCase = true))

        val rejected = proPurchaseCopy(ProPurchaseState.REJECTED)
        assertEquals("Pago rechazado", rejected.title)
        assertTrue(rejected.message.contains("método", ignoreCase = true))

        val network = proPurchaseCopy(ProPurchaseState.NETWORK_ERROR)
        assertEquals("Sin conexión", network.title)
        assertEquals("Reintentar", network.primary)

        val notOperative = proPurchaseCopy(ProPurchaseState.NOT_OPERATIVE)
        assertTrue(notOperative.title.contains("no operativa", ignoreCase = true))

        val activating = proPurchaseCopy(ProPurchaseState.ACTIVATING)
        assertTrue(activating.title.contains("activando", ignoreCase = true))
        assertTrue(activating.message.contains("sin volver a cobrar", ignoreCase = true))

        val activated = proPurchaseCopy(ProPurchaseState.ACTIVATED)
        assertEquals("Empezar a usar Pro", activated.primary)

        val restored = proPurchaseCopy(ProPurchaseState.RESTORE_SUCCESS)
        assertEquals("Pro restaurado", restored.title)

        val notFound = proPurchaseCopy(ProPurchaseState.RESTORE_NOT_FOUND)
        assertEquals("No encontramos una compra", notFound.title)
        assertEquals("Volver a Pro", notFound.primary)
    }

    @Test
    fun `waitlist dialog preloads the persisted email and allows editing it`() {
        val source = java.io.File("src/main/java/com/gastos/feature/settings/PremiumScreen.kt").readText()
        assertTrue(source.contains("uiState.settings.proWaitlistEmail.orEmpty()"))
        assertTrue(source.contains("waitlistSaved = false"))
        assertTrue(source.contains("waitlistEmail.trim() == uiState.settings.proWaitlistEmail"))
    }

    @Test
    fun `phase A waitlist copy is local only and does not promise a real notice`() {
        assertTrue(PRO_WAITLIST_NOTE.contains("este móvil"))
        assertTrue(PRO_WAITLIST_NOTE.contains("no se envía"))
        assertTrue(PRO_WAITLIST_NOTE.contains("Fase B"))
        assertFalse(PRO_WAITLIST_NOTE.contains("simulada", ignoreCase = true))
        assertFalse(PRO_WAITLIST_CTA.contains("Avísame", ignoreCase = true))
        assertTrue(PRO_WAITLIST_DIALOG_HELP.contains("no se envía"))
        assertTrue(PRO_WAITLIST_SAVED.contains("este móvil"))
    }

    @Test
    fun `pro account copy covers register login and link without promising free use`() {
        val register = proAccountCopy(ProAccountMode.REGISTER, ProFlowAction.PURCHASE, staticFlow = false)
        assertEquals("Cuenta para guardar Pro", register.title)
        assertTrue(register.subtitle.contains("Tus movimientos siguen"))
        assertFalse(register.helper.contains("Continuar sin cuenta"))

        val restoreLogin = proAccountCopy(ProAccountMode.LOGIN, ProFlowAction.RESTORE, staticFlow = false)
        assertEquals("Entra para restaurar Pro", restoreLogin.title)
        assertEquals("Entrar y restaurar", restoreLogin.cta)

        val link = proAccountCopy(ProAccountMode.LINK, ProFlowAction.LINK, staticFlow = false)
        assertEquals("Vincula tu cuenta para no perder Pro", link.title)
        assertEquals("Entrar y vincular", link.cta)
    }

    @Test
    fun `static pro flow never reaches play billing`() {
        assertEquals(ProPurchaseDecision.NotOperative, proPurchaseDecision(staticFlow = true))
        assertEquals(
            ProPurchaseDecision.NotOperative,
            proPurchaseDecision(staticFlow = true, accountRequired = false, hasProduct = true)
        )
        assertEquals(
            ProPurchaseDecision.Billing,
            proPurchaseDecision(staticFlow = false, accountRequired = false, hasProduct = true)
        )
        assertEquals(
            ProPurchaseDecision.Account,
            proPurchaseDecision(staticFlow = false, accountRequired = true, hasProduct = true)
        )
    }

    @Test
    fun `billing errors map to the right static state`() {
        assertEquals(
            ProPurchaseState.CANCELLED,
            proPurchaseStateFromBilling("Compra cancelada.", hasPendingPurchase = false)
        )
        assertEquals(
            ProPurchaseState.REJECTED,
            proPurchaseStateFromBilling("Error en la compra (código 5).", hasPendingPurchase = false)
        )
        assertEquals(
            ProPurchaseState.NETWORK_ERROR,
            proPurchaseStateFromBilling("No se pudo conectar con Google Play (código 6).", hasPendingPurchase = false)
        )
        assertEquals(
            ProPurchaseState.NETWORK_ERROR,
            proPurchaseStateFromBilling("Sin conexión.", hasPendingPurchase = false)
        )
        assertEquals(
            ProPurchaseState.PENDING,
            proPurchaseStateFromBilling(null, hasPendingPurchase = true)
        )
        assertNull(proPurchaseStateFromBilling(null, hasPendingPurchase = false))
    }

    @Test
    fun `static pro account copy says coming soon and never promises cloud`() {
        val copy = proAccountCopy(ProAccountMode.REGISTER, ProFlowAction.PURCHASE, staticFlow = true)
        assertTrue(copy.title.contains("próximamente", ignoreCase = true))
        assertEquals("Próximamente", copy.cta)
        val text = copy.subtitle + " " + copy.helper
        assertFalse(text.contains("nube", ignoreCase = true))
        assertFalse(text.contains("se guardan", ignoreCase = true))
        assertTrue(text.contains("Tus movimientos siguen en este móvil"))
    }

    @Test
    fun `delete copy separates account purchase and local data`() {
        val copy = deleteAccountCopy()
        assertTrue(copy.accountScope.contains("perfil", ignoreCase = true))
        assertTrue(copy.purchaseScope.contains("se conserva", ignoreCase = true))
        assertTrue(copy.purchaseScope.contains("finai_premium"))
        assertTrue(copy.subscriptionWarning.contains("NO cancela"))
        assertTrue(copy.subscriptionWarning.contains("finai_ai_150"))
        assertTrue(copy.localDataScope.contains("solo si marcas", ignoreCase = true))
        assertTrue(GOOGLE_PLAY_SUBSCRIPTIONS_URL.contains("package=com.gastos.ingresos"))
        assertEquals("Borrar también los datos de este móvil", copy.checkboxLabel)
    }
}
