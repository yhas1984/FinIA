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
        assertEquals(ReformCountryState.ES, ReformGate.stateFor("ES", true, null))
        assertEquals(ReformCountryState.ES, ReformGate.stateForCountry("es"))
        assertTrue(ReformGate.isEnabled(ReformCountryState.ES))
    }

    @Test
    fun `france mexico and other countries keep the current app`() {
        listOf("FR", "MX", "US", "DE", "GB").forEach { country ->
            val state = ReformGate.stateForCountry(country)
            assertEquals(ReformCountryState.NO_ES, state)
            assertFalse(ReformGate.isEnabled(state))
        }
    }

    @Test
    fun `unknown country is not enabled and asks the gate`() {
        assertEquals(ReformCountryState.UNKNOWN, ReformGate.stateFor(null, false, null))
        assertEquals(ReformCountryState.UNKNOWN, ReformGate.stateFor("", false, ""))
        assertFalse(ReformGate.isEnabled(ReformCountryState.UNKNOWN))
    }

    @Test
    fun `saved override wins over play billing`() {
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor("FR", true, "ES"))
        assertEquals(ReformCountryState.ES, ReformGate.stateFor("ES", true, "FR"))
    }

    @Test
    fun `play billing decides when there is no saved override`() {
        assertEquals(ReformCountryState.ES, ReformGate.stateFor(null, false, "ES"))
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor(null, false, "FR"))
        assertEquals(ReformCountryState.UNKNOWN, ReformGate.stateFor(null, false, null))
    }

    @Test
    fun `old backup without chosen flag does not enable reform outside spain`() {
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateAfterRestore("ES", null, "FR"))
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateAfterRestore("ES", false, "FR"))
        assertEquals(ReformCountryState.ES, ReformGate.stateAfterRestore("ES", true, "FR"))
        assertEquals(ReformCountryState.UNKNOWN, ReformGate.stateAfterRestore("ES", null, null))
    }

    @Test
    fun `debug override can force both paths`() {
        ReformGate.debugOverride = true
        assertEquals(ReformCountryState.ES, ReformGate.stateFor("US", true, null))
        ReformGate.debugOverride = false
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor("ES", true, null))
    }
}
