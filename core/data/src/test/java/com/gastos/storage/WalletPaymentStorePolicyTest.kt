package com.gastos.storage

import androidx.work.Operation
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletPaymentStorePolicyTest {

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
