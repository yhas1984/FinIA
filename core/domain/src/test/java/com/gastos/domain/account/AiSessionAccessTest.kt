package com.gastos.domain.account

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSessionAccessTest {

    private val now = 1_800_000_000_000L

    private fun session(
        lastStatusAtMs: Long? = now - 1_000L,
        expiresAt: String? = "2099-01-08T12:00:00Z"
    ) = AccountSessionState(
        sessionToken = "session-token",
        subscription = SubscriptionInfo(
            productId = "finai_ai_150",
            basePlanId = "mensual",
            estado = "ACTIVA",
            finPeriodoPlay = expiresAt
        ),
        managedAiEnabled = true,
        lastStatusAtMs = lastStatusAtMs
    )

    @Test
    fun `a fresh active session grants pro`() {
        assertTrue(AiSessionAccess.grantsPro(session(), nowMs = now))
    }

    @Test
    fun `a stale session does not grant pro and asks for reconnection`() {
        val stale = session(lastStatusAtMs = now - AiSessionAccess.CACHE_TTL_MS - 1L)

        assertFalse(AiSessionAccess.grantsPro(stale, nowMs = now))
        assertTrue(AiSessionAccess.needsReverification(stale, nowMs = now))
    }

    @Test
    fun `the session jwt is not the subscription expiry`() {
        val withShortJwt = session().copy(sessionExpiresAtMillis = now + 60 * 60 * 1000L)

        assertTrue(AiSessionAccess.grantsPro(withShortJwt, nowMs = now))
    }

    @Test
    fun `a future timestamp never grants pro`() {
        val rolledBack = session(lastStatusAtMs = now + 60_000L)

        assertFalse(AiSessionAccess.grantsPro(rolledBack, nowMs = now))
        assertTrue(AiSessionAccess.needsReverification(rolledBack, nowMs = now))
    }

    @Test
    fun `an ended paid period does not grant pro`() {
        val ended = session(expiresAt = "2026-01-01")

        assertFalse(AiSessionAccess.grantsPro(ended, nowMs = now))
    }

    @Test
    fun `a needs relink session never grants pro`() {
        val needsRelink = session().copy(needsRelink = true)

        assertFalse(AiSessionAccess.grantsPro(needsRelink, nowMs = now))
        assertFalse(AiSessionAccess.needsReverification(needsRelink, nowMs = now))
    }
}
