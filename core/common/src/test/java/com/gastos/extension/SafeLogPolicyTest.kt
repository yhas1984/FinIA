package com.gastos.extension

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-2 de la auditoría de seguridad: `SafeLog.w` y `Log.i` seguían
 * escribiendo en Logcat en release, incluido el periodo resuelto de una
 * consulta del usuario.
 */
class SafeLogPolicyTest {

    @Test
    fun `release warning does not leak the message payload`() {
        val message = "Periodo resuelto localmente: 2026-11 -> 2026-11"

        val released = SafeLogPolicy.warnMessage(message, isDebug = false)

        assertEquals(SafeLogPolicy.RELEASE_WARNING, released)
        assertFalse(released.contains("2026-11"))
    }

    @Test
    fun `debug warning keeps the full message`() {
        val message = "Periodo resuelto localmente: 2026-11 -> 2026-11"

        assertEquals(message, SafeLogPolicy.warnMessage(message, isDebug = true))
    }

    @Test
    fun `info is disabled in release`() {
        assertFalse(SafeLogPolicy.infoEnabled(isDebug = false))
        assertTrue(SafeLogPolicy.infoEnabled(isDebug = true))
    }
}
