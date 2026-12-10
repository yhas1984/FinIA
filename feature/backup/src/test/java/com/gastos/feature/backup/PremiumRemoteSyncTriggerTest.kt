package com.gastos.feature.backup

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PremiumRemoteSyncTriggerTest {

    @Test
    fun `restoring pro schedules the sheets outbox immediately`() = runTest {
        val premium = MutableStateFlow(false)
        val scheduled = mutableListOf<Long>()
        val job = launchPremiumRemoteSyncTrigger(premium) { scheduled += it }
        runCurrent()

        assertTrue("arrancar sin Pro no debe programar nada", scheduled.isEmpty())

        premium.value = true
        runCurrent()

        assertEquals("la transición false → true adelanta el outbox", listOf(0L), scheduled)
        job.cancelAndJoin()
    }

    @Test
    fun `starting with pro does not schedule a spurious sync`() = runTest {
        val premium = MutableStateFlow(true)
        val scheduled = mutableListOf<Long>()
        val job = launchPremiumRemoteSyncTrigger(premium) { scheduled += it }
        runCurrent()

        assertTrue(scheduled.isEmpty())
        job.cancelAndJoin()
    }
}
