package com.gastos.data.account

import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.SubscriptionInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LegacySessionStatusMigrationTest {

    private val now = 1_800_000_000_000L

    private fun activeSession(
        expiresAt: Long? = now + 60_000L,
        lastStatusAtMs: Long? = null,
        needsRelink: Boolean = false,
        managedAiEnabled: Boolean = true,
        subscription: SubscriptionInfo? = SubscriptionInfo(
            productId = "finai_ai_150",
            basePlanId = "mensual",
            estado = "ACTIVA"
        )
    ) = AccountSessionState(
        sessionToken = "legacy-token",
        sessionExpiresAtMillis = expiresAt,
        subscription = subscription,
        managedAiEnabled = managedAiEnabled,
        needsRelink = needsRelink,
        lastStatusAtMs = lastStatusAtMs
    )

    @Test
    fun `seeds a grace timestamp for a valid legacy session`() {
        val migrated = seedLegacyStatusTimestamp(activeSession(), now)

        assertEquals(now, migrated.lastStatusAtMs)
        assertEquals("legacy-token", migrated.sessionToken)
    }

    @Test
    fun `does not seed when the session token already expired`() {
        val migrated = seedLegacyStatusTimestamp(activeSession(expiresAt = now - 1L), now)

        assertNull(migrated.lastStatusAtMs)
    }

    @Test
    fun `does not seed when there is no session token`() {
        val migrated = seedLegacyStatusTimestamp(
            activeSession().copy(sessionToken = null),
            now
        )

        assertNull(migrated.lastStatusAtMs)
    }

    @Test
    fun `does not seed a session that needs relink`() {
        val migrated = seedLegacyStatusTimestamp(activeSession(needsRelink = true), now)

        assertNull(migrated.lastStatusAtMs)
    }

    @Test
    fun `does not overwrite an existing timestamp`() {
        val previous = now - 1_000L
        val migrated = seedLegacyStatusTimestamp(
            activeSession(lastStatusAtMs = previous),
            now
        )

        assertEquals(previous, migrated.lastStatusAtMs)
    }

    @Test
    fun `does not seed an inactive legacy session`() {
        val migrated = seedLegacyStatusTimestamp(
            activeSession(
                managedAiEnabled = false,
                subscription = SubscriptionInfo(
                    productId = "finai_ai_150",
                    basePlanId = "mensual",
                    estado = "VENCIDA"
                )
            ),
            now
        )

        assertNull(migrated.lastStatusAtMs)
    }
}
