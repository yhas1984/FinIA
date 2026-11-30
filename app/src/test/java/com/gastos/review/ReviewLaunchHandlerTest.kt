package com.gastos.review

import com.google.android.gms.tasks.Tasks
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewLaunchHandlerTest {

    @Test
    fun `successful launch marks review as asked and keeps guard`() {
        val coordinator = ReviewLaunchCoordinator()
        val handler = ReviewLaunchHandler(coordinator)
        var asked = false

        assertTrue(coordinator.tryAcquire())
        handler.launch(
            launchAction = { Tasks.forResult<Void>(null) },
            onMarkAsked = { asked = true }
        )

        assertTrue(asked)
        assertTrue(coordinator.isInFlight())
    }

    @Test
    fun `asynchronously failed task does not mark asked and releases guard`() {
        val coordinator = ReviewLaunchCoordinator()
        val handler = ReviewLaunchHandler(coordinator)
        var asked = false

        assertTrue(coordinator.tryAcquire())
        handler.launch(
            launchAction = { Tasks.forException<Void>(IllegalStateException("launch failed")) },
            onMarkAsked = { asked = true }
        )

        assertFalse(asked)
        assertFalse(coordinator.isInFlight())
        // Puede reintentarse en una próxima elegibilidad.
        assertTrue(coordinator.tryAcquire())
    }

    @Test
    fun `synchronous launch exception does not mark asked and releases guard`() {
        val coordinator = ReviewLaunchCoordinator()
        val handler = ReviewLaunchHandler(coordinator)
        var asked = false

        assertTrue(coordinator.tryAcquire())
        handler.launch(
            launchAction = { throw IllegalStateException("no Play Store") },
            onMarkAsked = { asked = true }
        )

        assertFalse(asked)
        assertFalse(coordinator.isInFlight())
    }

    @Test
    fun `handler does not acquire the guard itself`() {
        val coordinator = ReviewLaunchCoordinator()
        val handler = ReviewLaunchHandler(coordinator)
        var asked = false

        // Sin tryAcquire previo, el resultado no debe conceder la petición por su cuenta.
        handler.launch(
            launchAction = { Tasks.forResult<Void>(null) },
            onMarkAsked = { asked = true }
        )

        assertTrue(asked)
        assertFalse(coordinator.isInFlight())
    }
}
