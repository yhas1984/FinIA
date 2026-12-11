package com.gastos.review

import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewLaunchHandlerTest {

    private fun scope() = CoroutineScope(Dispatchers.Unconfined)

    @Test
    fun `successful launch marks review and releases guard only after persisting`() {
        val coordinator = ReviewLaunchCoordinator()
        val handler = ReviewLaunchHandler(coordinator, scope())
        var asked = false
        var guardHeldWhileMarking = false

        assertTrue(coordinator.tryAcquire())
        handler.launch(
            launchAction = { Tasks.forResult<Void>(null) },
            markAsked = {
                guardHeldWhileMarking = coordinator.isInFlight()
                asked = true
            }
        )

        assertTrue(asked)
        assertTrue(guardHeldWhileMarking)
        assertFalse(coordinator.isInFlight())
    }

    @Test
    fun `asynchronously failed task does not mark asked and releases guard`() {
        val coordinator = ReviewLaunchCoordinator()
        val handler = ReviewLaunchHandler(coordinator, scope())
        var asked = false

        assertTrue(coordinator.tryAcquire())
        handler.launch(
            launchAction = { Tasks.forException<Void>(IllegalStateException("launch failed")) },
            markAsked = { asked = true }
        )

        assertFalse(asked)
        assertFalse(coordinator.isInFlight())
        // Puede reintentarse en una próxima elegibilidad.
        assertTrue(coordinator.tryAcquire())
    }

    @Test
    fun `synchronous launch exception does not mark asked and releases guard`() {
        val coordinator = ReviewLaunchCoordinator()
        val handler = ReviewLaunchHandler(coordinator, scope())
        var asked = false

        assertTrue(coordinator.tryAcquire())
        handler.launch(
            launchAction = { throw IllegalStateException("no Play Store") },
            markAsked = { asked = true }
        )

        assertFalse(asked)
        assertFalse(coordinator.isInFlight())
    }

    @Test
    fun `persistence failure releases the guard but suppresses a relaunch in the same window`() {
        val coordinator = ReviewLaunchCoordinator()
        val handler = ReviewLaunchHandler(coordinator, scope())

        assertTrue(coordinator.tryAcquire())
        handler.launch(
            launchAction = { Tasks.forResult<Void>(null) },
            markAsked = { throw IllegalStateException("DataStore unavailable") }
        )

        assertFalse(coordinator.isInFlight())
        assertTrue(coordinator.isSuppressed())
        // Aunque el guard esté libre, una rotación no puede relanzar la reseña todavía.
        assertFalse(coordinator.tryAcquire())

        // Solo cuando la elegibilidad emite false (o un mark posterior funciona) se rearma.
        coordinator.clearSuppression()
        assertTrue(coordinator.tryAcquire())
    }

    @Test
    fun `handler does not acquire the guard itself`() {
        val coordinator = ReviewLaunchCoordinator()
        val handler = ReviewLaunchHandler(coordinator, scope())
        var asked = false

        // Sin tryAcquire previo, el resultado no debe conceder la petición por su cuenta.
        handler.launch(
            launchAction = { Tasks.forResult<Void>(null) },
            markAsked = { asked = true }
        )

        assertTrue(asked)
        assertFalse(coordinator.isInFlight())
    }
}
