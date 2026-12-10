package com.gastos.feature.backup

import com.gastos.repository.PremiumStatusProvider
import com.gastos.repository.PremiumVerification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** El worker no debe convertir un entitlement caducado o no verificable en un éxito silencioso. */
class CloudBackupWorkerEntitlementTest {

    @Test
    fun `active premium runs the backup`() {
        assertEquals(
            CloudBackupEntitlementDecision.RUN,
            cloudBackupDecision(PremiumVerification.ACTIVE)
        )
    }

    @Test
    fun `confirmed inactive premium skips with a visible error`() {
        assertEquals(
            CloudBackupEntitlementDecision.SKIP_INACTIVE,
            cloudBackupDecision(PremiumVerification.INACTIVE)
        )
    }

    @Test
    fun `unverified premium retries and records an error`() {
        assertEquals(
            CloudBackupEntitlementDecision.SKIP_UNVERIFIED,
            cloudBackupDecision(PremiumVerification.UNVERIFIED)
        )
    }

    @Test
    fun `default provider verifies from the current value without blocking`() = runBlocking {
        assertEquals(PremiumVerification.ACTIVE, provider(true).verifyFreshPremium(10))
        assertEquals(PremiumVerification.INACTIVE, provider(false).verifyFreshPremium(10))
    }

    private fun provider(premium: Boolean) = object : PremiumStatusProvider {
        override val isPremium = MutableStateFlow(premium)
    }
}
