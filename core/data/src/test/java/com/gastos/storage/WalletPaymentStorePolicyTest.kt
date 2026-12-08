package com.gastos.storage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletPaymentStorePolicyTest {

    @Test
    fun `disabled wallet never accepts a queued capture`() {
        assertFalse(WalletPaymentStore.mayCapture(enabled = false, session = "s", currentSession = "s"))
    }

    @Test
    fun `a capture with an old session cannot write after delete`() {
        assertFalse(WalletPaymentStore.mayCapture(enabled = true, session = "old", currentSession = "new"))
    }

    @Test
    fun `the current enabled session can capture`() {
        assertTrue(WalletPaymentStore.mayCapture(enabled = true, session = "s", currentSession = "s"))
    }
}
