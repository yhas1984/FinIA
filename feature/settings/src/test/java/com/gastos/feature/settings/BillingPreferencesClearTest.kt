package com.gastos.feature.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BillingPreferencesClearTest {

    @Test
    fun `clear removes encrypted and legacy billing keys`() {
        val encrypted = InMemoryBillingPreferences(
            mapOf("ack_token" to "ack", "ai_ack_token" to "ai-ack", "is_premium" to true)
        )
        val legacy = InMemoryBillingPreferences(mapOf("play_premium" to true, "ai_subscription_active" to true))

        assertTrue(clearBillingState(encrypted, legacy))
        assertTrue(encrypted.snapshot().isEmpty())
        assertTrue(legacy.snapshot().isEmpty())
    }

    @Test
    fun `clear reports a failure after trying both stores`() {
        val encrypted = InMemoryBillingPreferences(mapOf("ack_token" to "ack"))
        val legacy = object : BillingPreferences by InMemoryBillingPreferences(
            mapOf("play_premium" to true)
        ) {
            override fun clear(): Boolean = false
        }

        assertFalse(clearBillingState(encrypted, legacy))
        assertTrue(encrypted.snapshot().isEmpty())
    }

    @Test
    fun `a throwing store does not skip clearing the other one`() {
        val encrypted = object : BillingPreferences by InMemoryBillingPreferences(
            mapOf("ack_token" to "ack")
        ) {
            override fun clear(): Boolean = throw IllegalStateException("keystore")
        }
        val legacy = InMemoryBillingPreferences(mapOf("play_premium" to true))

        assertFalse(clearBillingState(encrypted, legacy))
        assertTrue(legacy.snapshot().isEmpty())
    }
}
