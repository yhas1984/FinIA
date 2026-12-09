package com.gastos.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cruce exacto del P2: recreación/rotación con supresión activa tras fallar `markReviewAsked()`.
 * La composición nueva arranca con `null` (DataStore aún no emitió) y luego recibe el `true` real
 * de la misma ventana: la supresión debe seguir bloqueando. Solo un `false` real la limpia.
 */
class ReviewEligibilityGateTest {

    @Test
    fun `recreated composition keeps suppression through null and the real true`() {
        val coordinator = ReviewLaunchCoordinator()
        val gate = ReviewEligibilityGate(coordinator)
        coordinator.suppressUntilEligibilityClears()

        // Composición nueva: initialValue = null, todavía sin lectura de DataStore.
        assertNull(gate.accept(null))
        assertTrue(coordinator.isSuppressed())
        assertFalse(coordinator.tryAcquire())

        // DataStore emite el true real de la misma ventana: no se relanza.
        assertEquals(true, gate.accept(true))
        assertTrue(coordinator.isSuppressed())
        assertFalse(coordinator.tryAcquire())

        // Emisión real false: la ventana se cerró y el guard se rearma.
        assertEquals(false, gate.accept(false))
        assertFalse(coordinator.isSuppressed())
        assertTrue(coordinator.tryAcquire())
        coordinator.release()

        // Siguiente ciclo: un true real ya puede lanzar.
        assertEquals(true, gate.accept(true))
        assertTrue(coordinator.tryAcquire())
        coordinator.release()
    }

    @Test
    fun `true emission never clears an active suppression`() {
        val coordinator = ReviewLaunchCoordinator()
        val gate = ReviewEligibilityGate(coordinator)
        coordinator.suppressUntilEligibilityClears()

        assertEquals(true, gate.accept(true))
        assertTrue(coordinator.isSuppressed())
        assertFalse(coordinator.tryAcquire())
    }

    @Test
    fun `false emission clears suppression even after a recreated composition`() {
        val coordinator = ReviewLaunchCoordinator()
        val gate = ReviewEligibilityGate(coordinator)
        coordinator.suppressUntilEligibilityClears()

        assertNull(gate.accept(null))
        assertEquals(false, gate.accept(false))
        assertFalse(coordinator.isSuppressed())
        assertTrue(coordinator.tryAcquire())
        coordinator.release()
    }
}
