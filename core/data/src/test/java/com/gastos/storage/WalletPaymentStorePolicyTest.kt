package com.gastos.storage

import androidx.work.Operation
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletPaymentStorePolicyTest {

    @Test
    fun `first connection and reconnect only accept payments from the active session`() {
        val now = 30_000_000L
        val start = now - 60_000
        for (window in listOf(120_000L, 6 * 60 * 60_000L)) {
            fun eligible(time: Long, posted: Long = time) =
                WalletPaymentStore.noticeInSession(time, posted, start, now, window)
            assertFalse(eligible(start - 1, now))
            assertFalse(eligible(now, start - 1))
            assertFalse(eligible(now + 1))
            assertTrue(eligible(start))
            assertTrue(eligible(now))
            assertFalse(WalletPaymentStore.noticeInSession(now - window - 1, now, 1, now, window))
        }
    }

    @Test
    fun `an opt-out keeps the accepted worker session`() {
        assertTrue(WalletPaymentStore.mayCapture(session = "s", storedSession = "s"))
    }

    @Test
    fun `an account deletion removes the stored session`() {
        assertFalse(WalletPaymentStore.mayCapture(session = "old", storedSession = ""))
        assertFalse(WalletPaymentStore.mayCapture(session = "old", storedSession = "new"))
    }

    @Test
    fun `only a new opt-in starts a new session`() {
        assertFalse(WalletPaymentStore.shouldStartWalletSession(enabled = false, wasEnabled = true, hasSession = true))
        assertTrue(WalletPaymentStore.shouldStartWalletSession(enabled = true, wasEnabled = false, hasSession = true))
        assertTrue(WalletPaymentStore.shouldStartWalletSession(enabled = true, wasEnabled = true, hasSession = false))
        assertFalse(WalletPaymentStore.shouldStartWalletSession(enabled = true, wasEnabled = true, hasSession = true))
    }

    @Test
    fun `work cancellation only reports success for operation success`() {
        assertTrue(WalletPaymentStore.isWorkCancellationSuccessful(Operation.SUCCESS))
        assertFalse(WalletPaymentStore.isWorkCancellationSuccessful(Operation.State.FAILURE(RuntimeException("cancel failed"))))
        assertFalse(WalletPaymentStore.isWorkCancellationSuccessful(Operation.IN_PROGRESS))
    }
}
