package com.gastos.review

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogVisibilityTrackerTest {

    @Test
    fun `overlapping transition keeps incoming dialog open after outgoing disposes`() {
        val tracker = DialogVisibilityTracker()
        val outgoing = Any()
        val incoming = Any()

        // La saliente notifica que no tiene diálogo; la entrante abre uno durante el crossfade.
        tracker.update(outgoing, false)
        tracker.update(incoming, true)
        assertTrue(tracker.hasOpenDialog())

        // Al final del crossfade, el DisposableEffect de la saliente limpia solo su clave.
        tracker.update(outgoing, false)

        assertTrue(tracker.hasOpenDialog())
    }

    @Test
    fun `normal close releases blocking when the only open instance leaves`() {
        val tracker = DialogVisibilityTracker()
        val only = Any()

        tracker.update(only, true)
        assertTrue(tracker.hasOpenDialog())

        tracker.update(only, false)
        assertFalse(tracker.hasOpenDialog())
    }

    @Test
    fun `closing one screen dialog does not clear another open instance`() {
        val tracker = DialogVisibilityTracker()
        val first = Any()
        val second = Any()

        tracker.update(first, true)
        tracker.update(second, true)
        tracker.update(first, false)

        assertTrue(tracker.hasOpenDialog())

        tracker.update(second, false)
        assertFalse(tracker.hasOpenDialog())
    }
}
