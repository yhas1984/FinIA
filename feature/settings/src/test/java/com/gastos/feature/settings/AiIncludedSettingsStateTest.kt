package com.gastos.feature.settings

import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.domain.account.SubscriptionInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiIncludedSettingsStateTest {

    private fun activeSession() = AccountSessionState(
        sessionToken = "session-1",
        subscription = SubscriptionInfo(
            productId = "finai_ai_150",
            basePlanId = "mensual",
            estado = "ACTIVA"
        ),
        quota = QuotaSnapshot(escaneosRestantes = 120, consultasRestantes = 118),
        managedAiEnabled = true,
        lastStatusAtMs = System.currentTimeMillis()
    )

    @Test
    fun `focused premium puts the included AI section before the pro card`() {
        assertTrue(premiumAiSectionAtTop(focusAiIncluded = true, isAiIncludedEnabled = true))
        assertFalse(premiumAiSectionAtTop(focusAiIncluded = false, isAiIncludedEnabled = true))
        assertFalse(premiumAiSectionAtTop(focusAiIncluded = true, isAiIncludedEnabled = false))
    }

    @Test
    fun `an AI subscriber never shows the lifetime pro state`() {
        assertEquals(
            PremiumPlanStatus.AI_INCLUDED_PRO,
            premiumPlanStatus(hasLifetimePro = false, isAiSubscriptionActive = true, isAiSessionLinked = false)
        )
        assertEquals(
            PremiumPlanStatus.AI_INCLUDED_PRO,
            premiumPlanStatus(hasLifetimePro = false, isAiSubscriptionActive = false, isAiSessionLinked = true)
        )
        assertEquals(
            PremiumPlanStatus.NONE,
            premiumPlanStatus(hasLifetimePro = false, isAiSubscriptionActive = false, isAiSessionLinked = false)
        )
        assertEquals(
            PremiumPlanStatus.AI_INCLUDED_STALE,
            premiumPlanStatus(
                hasLifetimePro = false,
                isAiSubscriptionActive = false,
                isAiSessionLinked = false,
                isAiSessionStale = true
            )
        )
    }

    @Test
    fun `lifetime pro keeps priority when the AI subscription is also active`() {
        assertEquals(
            PremiumPlanStatus.LIFETIME_PRO,
            premiumPlanStatus(hasLifetimePro = true, isAiSubscriptionActive = true, isAiSessionLinked = true)
        )
    }

    @Test
    fun `active linked session is shown as active`() {
        assertEquals(
            AiIncludedLinkStatus.ACTIVE,
            aiIncludedLinkStatus(activeSession(), playSubscriptionActive = true)
        )
    }

    @Test
    fun `legacy managed session without subscription detail is active in settings`() {
        val inherited = AccountSessionState(
            sessionToken = "legacy-session",
            subscription = null,
            managedAiEnabled = true,
            lastStatusAtMs = System.currentTimeMillis()
        )
        assertEquals(
            AiIncludedLinkStatus.ACTIVE,
            aiIncludedLinkStatus(inherited, playSubscriptionActive = false)
        )
    }

    @Test
    fun `a linked session older than seven days asks to reconnect instead of showing active`() {
        val stale = activeSession().copy(
            lastStatusAtMs = System.currentTimeMillis() - 8L * 24L * 60L * 60L * 1000L
        )
        assertEquals(
            AiIncludedLinkStatus.STALE,
            aiIncludedLinkStatus(stale, playSubscriptionActive = false)
        )
        val inheritedWithoutTimestamp = AccountSessionState(
            sessionToken = "legacy-session",
            subscription = null,
            managedAiEnabled = true
        )
        assertEquals(
            AiIncludedLinkStatus.STALE,
            aiIncludedLinkStatus(inheritedWithoutTimestamp, playSubscriptionActive = false)
        )
    }

    @Test
    fun `needs relink or a play purchase without session is shown as pending`() {
        assertEquals(
            AiIncludedLinkStatus.PENDING_LINK,
            aiIncludedLinkStatus(
                activeSession().copy(needsRelink = true),
                playSubscriptionActive = true
            )
        )
        assertEquals(
            AiIncludedLinkStatus.PENDING_LINK,
            aiIncludedLinkStatus(AccountSessionState(), playSubscriptionActive = true)
        )
    }

    @Test
    fun `without session or play subscription the service is inactive`() {
        assertEquals(
            AiIncludedLinkStatus.INACTIVE,
            aiIncludedLinkStatus(AccountSessionState(), playSubscriptionActive = false)
        )
    }
}
