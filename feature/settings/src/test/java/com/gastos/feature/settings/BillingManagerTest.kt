package com.gastos.feature.settings

import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.SubscriptionInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BillingManagerTest {

    private fun session(estado: String? = "ACTIVA", needsRelink: Boolean = false) =
        AccountSessionState(
            sessionToken = "session-1",
            subscription = estado?.let {
                SubscriptionInfo(productId = "finai_ai_150", basePlanId = "mensual", estado = it)
            },
            managedAiEnabled = true,
            needsRelink = needsRelink
        )
    @Test
    fun `debug override keeps premium active in debug builds`() {
        assertTrue(BillingManager.resolvePremium(
            isDebugBuild = true,
            playEntitled = false,
            debugOverride = true
        ))
    }

    @Test
    fun `debug override is ignored in release builds`() {
        assertFalse(BillingManager.resolvePremium(
            isDebugBuild = false,
            playEntitled = false,
            debugOverride = true
        ))
    }

    @Test
    fun `play entitlement always enables premium`() {
        assertTrue(BillingManager.resolvePremium(
            isDebugBuild = false,
            playEntitled = true,
            debugOverride = false
        ))
    }

    @Test
    fun `ai subscription alone grants effective premium without lifetime pro`() {
        assertTrue(BillingManager.resolvePremium(
            isDebugBuild = false,
            playEntitled = false,
            debugOverride = false,
            aiSubscriptionActive = true
        ))
        assertFalse(BillingManager.resolveLifetimePro(
            isDebugBuild = false,
            playEntitled = false,
            debugOverride = false
        ))
    }

    @Test
    fun `cancelling ai subscription removes premium when there is no lifetime pro`() {
        assertFalse(BillingManager.resolvePremium(
            isDebugBuild = false,
            playEntitled = false,
            debugOverride = false,
            aiSubscriptionActive = false
        ))
    }

    @Test
    fun `verified linked session grants premium even with play inactive`() {
        assertTrue(BillingManager.sessionGrantsPro(session(), accountDeleted = false))
        assertTrue(BillingManager.resolvePremium(
            isDebugBuild = false,
            playEntitled = false,
            debugOverride = false,
            aiSubscriptionActive = false,
            sessionEntitled = true
        ))
    }

    @Test
    fun `session needing relink does not grant premium without play`() {
        assertFalse(BillingManager.sessionGrantsPro(session(needsRelink = true), accountDeleted = false))
        assertFalse(BillingManager.sessionGrantsPro(AccountSessionState(), accountDeleted = false))
        assertFalse(BillingManager.resolvePremium(
            isDebugBuild = false,
            playEntitled = false,
            debugOverride = false,
            sessionEntitled = false
        ))
    }

    @Test
    fun `account deletion seal overrides a valid session`() {
        assertFalse(BillingManager.sessionGrantsPro(session(), accountDeleted = true))
    }

    @Test
    fun `legacy managed session without subscription detail grants premium`() {
        val inherited = AccountSessionState(
            sessionToken = "old-session",
            subscription = null,
            managedAiEnabled = true
        )
        assertTrue(BillingManager.sessionGrantsPro(inherited, accountDeleted = false))
    }

    @Test
    fun `local ai flag expires after seven days without a Play sync`() {
        val now = 1_700_000_000_000L
        assertTrue(BillingManager.aiCacheFresh(now - 6 * 24 * 60 * 60 * 1000L, now))
        assertTrue(BillingManager.aiCacheFresh(now, now))
        assertFalse(BillingManager.aiCacheFresh(now - 8 * 24 * 60 * 60 * 1000L, now))
        assertFalse(BillingManager.aiCacheFresh(0L, now))
    }

    @Test
    fun `with both entitlements cancelling either one keeps effective premium`() {
        assertTrue(BillingManager.resolvePremium(false, true, false, true))
        assertTrue(BillingManager.resolvePremium(false, true, false, false))
        assertTrue(BillingManager.resolvePremium(false, false, false, true))
        assertFalse(BillingManager.resolvePremium(false, false, false, false))
        assertTrue(BillingManager.resolveLifetimePro(false, true, false))
        assertFalse(BillingManager.resolveLifetimePro(false, false, false))
    }

    @Test
    fun `ack backoff grows and caps`() {
        assertTrue(BillingManager.nextAckDelayMillis(1) > BillingManager.nextAckDelayMillis(0))
        assertTrue(BillingManager.nextAckDelayMillis(8) >= BillingManager.nextAckDelayMillis(5))
    }

    @Test
    fun `verification notice stays empty without failures`() {
        assertNull(BillingManager.buildVerificationNotice(playEntitled = true, lastVerifiedAt = System.currentTimeMillis(), hasFailure = false))
    }

    @Test
    fun `verification notice warns when premium cached after failure`() {
        assertTrue(
            BillingManager.buildVerificationNotice(
                playEntitled = true,
                lastVerifiedAt = System.currentTimeMillis(),
                hasFailure = true
            ).orEmpty().isNotBlank()
        )
    }
}
