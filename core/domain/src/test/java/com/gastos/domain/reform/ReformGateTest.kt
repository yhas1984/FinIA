package com.gastos.domain.reform

import com.gastos.domain.model.UserProfileMode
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
    fun `play spain enables and play france keeps the current app`() {
        assertEquals(ReformCountryState.ES, ReformGate.stateFor(null, false, "ES", null))
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor(null, false, "FR", null))
        assertTrue(ReformGate.isEnabled(ReformCountryState.ES))
        assertFalse(ReformGate.isEnabled(ReformCountryState.NO_ES))
    }

    @Test
    fun `fiscal country wins over play`() {
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor("FR", true, "ES", UserProfileMode.AUTONOMO))
        assertEquals(ReformCountryState.ES, ReformGate.stateFor("ES", true, "FR", UserProfileMode.PARTICULAR))
    }

    @Test
    fun `unknown country decides by profile`() {
        assertEquals(ReformCountryState.ES, ReformGate.stateFor(null, false, null, UserProfileMode.AUTONOMO))
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor(null, false, null, UserProfileMode.PARTICULAR))
        assertEquals(ReformCountryState.ES, ReformGate.stateFor(null, false, null, null))
    }

    @Test
    fun `debug override can force both paths`() {
        ReformGate.setDebugOverride(true, isDebug = true)
        assertEquals(ReformCountryState.ES, ReformGate.stateFor(null, false, "FR", UserProfileMode.PARTICULAR))
        ReformGate.setDebugOverride(false, isDebug = true)
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor("ES", true, "ES", UserProfileMode.AUTONOMO))
    }

    @Test
    fun `release builds ignore the debug override`() {
        ReformGate.setDebugOverride(true, isDebug = false)
        assertEquals(ReformCountryState.NO_ES, ReformGate.stateFor(null, false, "FR", null))
        assertEquals(ReformCountryState.ES, ReformGate.stateFor(null, false, "ES", null))
    }
}
