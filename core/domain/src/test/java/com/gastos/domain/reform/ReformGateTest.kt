package com.gastos.domain.reform

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReformGateTest {

    @After
    fun clearOverride() {
        ReformGate.setDebugOverride(null, isDebug = true)
    }

    @Test
    fun `spain enables the reform`() {
        assertEquals(ReformCountryState.ES, ReformGate.stateFor(null, "ES", true, null))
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
        assertEquals(ReformCountryState.UNKNOWN, ReformGate.stateFor(null, null, false, null))
        assertEquals(ReformCountryState.UNKNOWN, ReformGate.stateFor(null, "", false, ""))
        assertFalse(ReformGate.isEnabled(ReformCountryState.UNKNOWN))
    }

    @Test
    fun `saved override wins over play billing`() {
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor(null, "FR", true, "ES"))
        assertEquals(ReformCountryState.ES, ReformGate.stateFor(null, "ES", true, "FR"))
    }

    @Test
    fun `play billing decides when there is no saved override`() {
        assertEquals(ReformCountryState.ES, ReformGate.stateFor(null, null, false, "ES"))
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor(null, null, false, "FR"))
        assertEquals(ReformCountryState.UNKNOWN, ReformGate.stateFor(null, null, false, null))
    }

    @Test
    fun `old backup without chosen flag does not enable reform outside spain`() {
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateAfterRestore("ES", null, null, "FR"))
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateAfterRestore("ES", false, null, "FR"))
        assertEquals(ReformCountryState.ES, ReformGate.stateAfterRestore("ES", true, null, "FR"))
        assertEquals(ReformCountryState.UNKNOWN, ReformGate.stateAfterRestore("ES", null, null, null))
    }

    @Test
    fun `other country override wins and does not need a fiscal country`() {
        assertEquals(
            ReformCountryState.NO_ES,
            ReformGate.stateFor(ReformGate.OTHER, "ES", true, "ES")
        )
        assertEquals(
            ReformCountryState.ES,
            ReformGate.stateFor(ReformGate.SPAIN, "FR", true, "FR")
        )
    }

    @Test
    fun `rescue row only appears in legacy, never with the reform already active`() {
        // Play ES ya en 2.0: oculta.
        assertFalse(ReformGate.shouldShowRescue(true, null, null, false, "ES"))
        // Play FR / UNKNOWN en legacy: visible.
        assertTrue(ReformGate.shouldShowRescue(false, null, null, false, "FR"))
        assertTrue(ReformGate.shouldShowRescue(false, null, null, false, null))
        assertFalse(ReformGate.shouldShowRescue(false, null, "ES", true, "FR"))
    }

    @Test
    fun `debug override can force both paths`() {
        ReformGate.setDebugOverride(true, isDebug = true)
        assertEquals(ReformCountryState.ES, ReformGate.stateFor(null, "US", true, null))
        ReformGate.setDebugOverride(false, isDebug = true)
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor(null, "ES", true, null))
    }

    @Test
    fun `release builds ignore the debug override`() {
        ReformGate.setDebugOverride(true, isDebug = false)
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor(null, "US", true, null))
        assertEquals(ReformCountryState.ES, ReformGate.stateFor(null, "ES", true, null))
    }
}
