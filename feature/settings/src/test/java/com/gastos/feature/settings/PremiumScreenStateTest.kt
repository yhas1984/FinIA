package com.gastos.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumScreenStateTest {

    @Test
    fun `an active linked subscription stays linked when quota disables managed mode`() {
        val session = com.gastos.domain.account.AccountSessionState(
            sessionToken = "session-1",
            subscription = com.gastos.domain.account.SubscriptionInfo(
                productId = "finai_ai_150",
                basePlanId = "mensual",
                estado = "ACTIVA"
            ),
            managedAiEnabled = false,
            warning = "Has agotado tu cuota mensual",
            lastStatusAtMs = System.currentTimeMillis()
        )

        assertTrue(aiSubscriptionLinked(session))
    }

    @Test
    fun `a session token without managed mode is not shown as linked`() {
        assertTrue(
            aiSubscriptionLinked(
                com.gastos.domain.account.AccountSessionState(
                    sessionToken = "session-token",
                    managedAiEnabled = true,
                    lastStatusAtMs = System.currentTimeMillis()
                )
            )
        )
        assertFalse(
            aiSubscriptionLinked(
                com.gastos.domain.account.AccountSessionState(
                    sessionToken = "session-token",
                    managedAiEnabled = false
                )
            )
        )
        assertFalse(aiSubscriptionLinked(com.gastos.domain.account.AccountSessionState()))
    }

    @Test
    fun `active play subscription without link only offers linking`() {
        val state = aiIncludedPurchaseState(
            monthlyPrice = "5,99 €",
            annualPrice = "79,99 €",
            isPlayActive = true,
            isLinked = false
        )

        assertTrue(state.showLink)
        assertFalse(state.showPurchaseButtons)
        assertFalse(state.monthlyEnabled)
        assertFalse(state.annualEnabled)
    }

    @Test
    fun `linked subscription hides linking and blocks a second purchase`() {
        val state = aiIncludedPurchaseState(
            monthlyPrice = "5,99 €",
            annualPrice = "79,99 €",
            isPlayActive = true,
            isLinked = true
        )

        assertFalse(state.showLink)
        assertFalse(state.showPurchaseButtons)
        assertFalse(state.monthlyEnabled)
        assertFalse(state.annualEnabled)
    }

    @Test
    fun `without a play subscription both plans stay available`() {
        val state = aiIncludedPurchaseState(
            monthlyPrice = "5,99 €",
            annualPrice = "79,99 €",
            isPlayActive = false,
            isLinked = false
        )

        assertFalse(state.showLink)
        assertTrue(state.showPurchaseButtons)
        assertTrue(state.monthlyEnabled)
        assertTrue(state.annualEnabled)
    }

    @Test
    fun `a pending AI purchase keeps the plans visible but disabled`() {
        val state = aiIncludedPurchaseState(
            monthlyPrice = "5,99 €",
            annualPrice = "79,99 €",
            isPlayActive = false,
            isLinked = false,
            hasPendingPurchase = true
        )

        assertTrue(state.showPurchaseButtons)
        assertFalse(state.monthlyEnabled)
        assertFalse(state.annualEnabled)
    }

    @Test
    fun `missing prices keep the plan disabled while play loads`() {
        val state = aiIncludedPurchaseState(
            monthlyPrice = null,
            annualPrice = null,
            isPlayActive = false,
            isLinked = false
        )

        assertFalse(state.monthlyEnabled)
        assertFalse(state.annualEnabled)
    }
    @Test
    fun `the recommended badge moves to its own line at 200 percent`() {
        assertFalse(aiIncludedBadgeOnOwnLine(1.0f))
        assertFalse(aiIncludedBadgeOnOwnLine(1.5f))
        assertTrue(aiIncludedBadgeOnOwnLine(1.6f))
        assertTrue(aiIncludedBadgeOnOwnLine(2.0f))
    }

    @Test
    fun `a device unlinked from the slots never offers buying again`() {
        val state = aiIncludedPurchaseState(
            monthlyPrice = "5,99 €",
            annualPrice = "79,99 €",
            isPlayActive = false,
            isLinked = false,
            isDeviceUnlinked = true
        )

        assertFalse(state.showLink)
        assertFalse(state.showReconnect)
        assertFalse(state.showPurchaseButtons)
        assertFalse(state.monthlyEnabled)
        assertFalse(state.annualEnabled)
    }

    @Test
    fun `needsRelink hides the link until the subscription is verified again`() {
        val session = com.gastos.domain.account.AccountSessionState(
            sessionToken = "session-1",
            subscription = com.gastos.domain.account.SubscriptionInfo(
                productId = "finai_ai_150",
                basePlanId = "mensual",
                estado = "ACTIVA"
            ),
            managedAiEnabled = false,
            needsRelink = true,
            lastStatusAtMs = System.currentTimeMillis()
        )

        assertFalse(aiSubscriptionLinked(session))
    }

    @Test
    fun `a session without fresh verification is not linked and offers reconnect`() {
        val stale = com.gastos.domain.account.AccountSessionState(
            sessionToken = "session-1",
            subscription = com.gastos.domain.account.SubscriptionInfo(
                productId = "finai_ai_150",
                basePlanId = "mensual",
                estado = "ACTIVA"
            ),
            managedAiEnabled = true,
            lastStatusAtMs = System.currentTimeMillis() - 8L * 24L * 60L * 60L * 1000L
        )
        assertFalse(aiSubscriptionLinked(stale))
        assertTrue(aiSessionNeedsReverification(stale))
        val purchase = aiIncludedPurchaseState(
            monthlyPrice = "5,99 €",
            annualPrice = "79,99 €",
            isPlayActive = false,
            isLinked = false,
            isSessionStale = true
        )
        assertTrue(purchase.showReconnect)
        assertFalse(purchase.showPurchaseButtons)
        assertFalse(purchase.monthlyEnabled)
        assertFalse(purchase.annualEnabled)
    }

    @Test
    fun `see plans stays hidden while the device is unlinked`() {
        assertTrue(aiIncludedSeePlansVisible(monthlyPrice = null, isPriceLoading = false, isDeviceUnlinked = false))
        assertFalse(aiIncludedSeePlansVisible(monthlyPrice = null, isPriceLoading = false, isDeviceUnlinked = true))
        assertFalse(aiIncludedSeePlansVisible(monthlyPrice = null, isPriceLoading = true, isDeviceUnlinked = false))
        assertFalse(
            aiIncludedSeePlansVisible(monthlyPrice = "5,99 €", isPriceLoading = false, isDeviceUnlinked = false)
        )
    }

    @Test
    fun `recovery dialog warns that the replaced phone loses access`() {
        assertTrue(DEVICE_RECOVERY_DIALOG_TEXT.contains("perderá el acceso a la IA"))
        assertTrue(DEVICE_RECOVERY_DIALOG_TEXT.contains("Los otros dos seguirán vinculados"))
    }

    @Test
    fun `a stored pro is shown as checking until Play confirms it`() {
        assertEquals(
            PremiumPlanStatus.CHECKING,
            premiumPlanStatus(
                hasLifetimePro = true,
                isAiSubscriptionActive = false,
                isAiSessionLinked = false,
                isPurchaseStateKnown = false
            )
        )
        assertEquals(
            PremiumPlanStatus.LIFETIME_PRO,
            premiumPlanStatus(
                hasLifetimePro = true,
                isAiSubscriptionActive = false,
                isAiSessionLinked = false,
                isPurchaseStateKnown = true
            )
        )
        assertEquals(
            PremiumPlanStatus.NONE,
            premiumPlanStatus(
                hasLifetimePro = false,
                isAiSubscriptionActive = false,
                isAiSessionLinked = false,
                isPurchaseStateKnown = true
            )
        )
    }

    @Test
    fun `pro purchase only appears after Play confirmed there is no purchase`() {
        assertTrue(
            premiumBuyVisible(
                hasLifetimePro = false,
                hasStoredLifetimePro = false,
                isPurchaseStateKnown = true,
                isBillingConnecting = false,
                hasPrice = true,
                staticFlow = false
            )
        )
        assertFalse(
            "una compra guardada no se vuelve a comprar",
            premiumBuyVisible(false, true, true, false, true, false)
        )
        assertFalse(
            "mientras Play no responde no se ofrece comprar",
            premiumBuyVisible(false, false, false, false, true, false)
        )
        assertFalse(
            "con Billing conectando no se ofrece comprar",
            premiumBuyVisible(false, false, true, true, true, false)
        )
        assertFalse(
            "un Pro activo no enseña compra",
            premiumBuyVisible(true, false, true, false, true, false)
        )
        assertFalse(
            "el flujo estático no compra",
            premiumBuyVisible(false, false, true, false, true, true)
        )
    }
}
