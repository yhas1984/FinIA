package com.gastos.domain.reform

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReformGateTest {

    @After
    fun clearOverride() {
        ReformGate.debugOverride = null
    }

    @Test
    fun `spain enables the reform`() {
        assertTrue(ReformGate.isEnabled("ES"))
        assertTrue(ReformGate.isEnabled("es"))
    }

    @Test
    fun `other countries keep the current app`() {
        listOf("US", "FR", "DE", "GB").forEach { country ->
            assertFalse(country, ReformGate.isEnabled(country))
        }
    }

    @Test
    fun `missing country falls back to spain`() {
        assertEquals("ES", ReformGate.resolveCountry(null, null, null))
        assertTrue(ReformGate.isEnabled(null))
        assertTrue(ReformGate.isEnabled(""))
    }

    @Test
    fun `user country wins over system and sim`() {
        assertEquals("US", ReformGate.resolveCountry("us", "ES", "ES"))
        assertEquals("FR", ReformGate.resolveCountry(null, "fr", "ES"))
        assertEquals("DE", ReformGate.resolveCountry(null, "", "de"))
    }

    @Test
    fun `debug override can force both paths`() {
        ReformGate.debugOverride = true
        assertTrue(ReformGate.isEnabled("US"))
        ReformGate.debugOverride = false
        assertFalse(ReformGate.isEnabled("ES"))
    }
}
