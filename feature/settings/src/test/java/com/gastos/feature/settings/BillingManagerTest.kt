package com.gastos.feature.settings

import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.SubscriptionInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BillingManagerTest {

    private val now = 1_700_000_000_000L
    private val day = 24L * 60L * 60L * 1000L

    private fun session(
        estado: String? = "ACTIVA",
        needsRelink: Boolean = false,
        checkedAt: Long? = now - day,
        expiresAt: Long? = null,
        periodEnd: String? = null
    ) =
        AccountSessionState(
            sessionToken = "session-1",
            sessionExpiresAtMillis = expiresAt,
            subscription = estado?.let {
                SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = it,
                    finPeriodoPlay = periodEnd
                )
            },
            managedAiEnabled = true,
            needsRelink = needsRelink,
            lastStatusAtMs = checkedAt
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
        assertTrue(BillingManager.sessionGrantsPro(session(), accountDeleted = false, nowMs = now))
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
        assertFalse(BillingManager.sessionGrantsPro(session(needsRelink = true), accountDeleted = false, nowMs = now))
        assertFalse(BillingManager.sessionGrantsPro(AccountSessionState(), accountDeleted = false, nowMs = now))
        assertFalse(BillingManager.resolvePremium(
            isDebugBuild = false,
            playEntitled = false,
            debugOverride = false,
            sessionEntitled = false
        ))
    }

    @Test
    fun `account deletion seal overrides a valid session`() {
        assertFalse(BillingManager.sessionGrantsPro(session(), accountDeleted = true, nowMs = now))
    }

    @Test
    fun `legacy managed session without subscription detail grants premium`() {
        val inherited = AccountSessionState(
            sessionToken = "old-session",
            subscription = null,
            managedAiEnabled = true,
            lastStatusAtMs = now - day
        )
        assertTrue(BillingManager.sessionGrantsPro(inherited, accountDeleted = false, nowMs = now))
    }

    @Test
    fun `linked session stops granting premium after seven days without verification`() {
        assertTrue(
            BillingManager.sessionGrantsPro(
                session(checkedAt = now - 6 * day),
                accountDeleted = false,
                nowMs = now
            )
        )
        assertFalse(
            BillingManager.sessionGrantsPro(
                session(checkedAt = now - 8 * day),
                accountDeleted = false,
                nowMs = now
            )
        )
        // Instalaciones antiguas sin timestamp: no conceden Pro hasta reverificar.
        assertFalse(
            BillingManager.sessionGrantsPro(
                session(checkedAt = null),
                accountDeleted = false,
                nowMs = now
            )
        )
    }

    @Test
    fun `future verification timestamp never grants premium`() {
        assertFalse(
            BillingManager.sessionGrantsPro(
                session(checkedAt = now + day),
                accountDeleted = false,
                nowMs = now
            )
        )
    }

    @Test
    fun `stale session needs reverification while a fresh one does not`() {
        assertFalse(
            BillingManager.sessionNeedsReverification(
                session(checkedAt = now - day),
                accountDeleted = false,
                nowMs = now
            )
        )
        assertTrue(
            BillingManager.sessionNeedsReverification(
                session(checkedAt = now - 8 * day),
                accountDeleted = false,
                nowMs = now
            )
        )
        assertTrue(
            BillingManager.sessionNeedsReverification(
                session(checkedAt = null),
                accountDeleted = false,
                nowMs = now
            )
        )
        assertTrue(
            BillingManager.sessionNeedsReverification(
                session(checkedAt = now + day),
                accountDeleted = false,
                nowMs = now
            )
        )
        // Un periodo ya vencido no es «pendiente de verificar», es inactivo.
        assertFalse(
            BillingManager.sessionNeedsReverification(
                session(checkedAt = now - 8 * day, periodEnd = "2026-01-01"),
                accountDeleted = false,
                nowMs = 1_800_000_000_000L
            )
        )
    }

    @Test
    fun `expired session JWT keeps pro while the paid period and status are fresh`() {
        // El JWT de 24 h solo limita las llamadas a /v2/ai/*: no es el fin de la suscripción.
        assertTrue(
            BillingManager.sessionGrantsPro(
                session(expiresAt = now - 1),
                accountDeleted = false,
                nowMs = now
            )
        )
        assertFalse(
            BillingManager.sessionGrantsPro(
                session(periodEnd = "2026-01-01"),
                accountDeleted = false,
                nowMs = 1_800_000_000_000L
            )
        )
        assertTrue(
            BillingManager.sessionGrantsPro(
                session(periodEnd = "2027-01-01"),
                accountDeleted = false,
                nowMs = now
            )
        )
    }

    @Test
    fun `play period end date keeps access through the end of that day`() {
        val midday = java.time.LocalDate.parse("2026-01-01")
            .atTime(12, 0)
            .toInstant(java.time.ZoneOffset.UTC)
            .toEpochMilli()
        assertFalse(BillingManager.playPeriodEnded("2026-01-01", midday))
        assertTrue(
            BillingManager.playPeriodEnded(
                "2026-01-01",
                midday + 24L * 60L * 60L * 1000L
            )
        )
    }

    @Test
    fun `fresh verification resolves active inactive and unverified`() {
        assertEquals(
            com.gastos.repository.PremiumVerification.ACTIVE,
            BillingManager.resolvePremiumVerification(isPremium = true, queryCompleted = false)
        )
        assertEquals(
            com.gastos.repository.PremiumVerification.INACTIVE,
            BillingManager.resolvePremiumVerification(isPremium = false, queryCompleted = true)
        )
        assertEquals(
            com.gastos.repository.PremiumVerification.UNVERIFIED,
            BillingManager.resolvePremiumVerification(isPremium = false, queryCompleted = false)
        )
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
