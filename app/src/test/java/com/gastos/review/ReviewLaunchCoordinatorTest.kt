package com.gastos.review

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewLaunchCoordinatorTest {

    @Test
    fun `only one review request can be in flight across activity recreations`() {
        // Simula la instancia compartida que sobrevive a la rotación de la activity.
        val coordinator = ReviewLaunchCoordinator()

        assertTrue(coordinator.tryAcquire())
        assertTrue(coordinator.isInFlight())
        assertFalse(coordinator.tryAcquire())
        assertFalse(coordinator.tryAcquire())
    }

    @Test
    fun `release on failed request allows a later attempt`() {
        val coordinator = ReviewLaunchCoordinator()

        assertTrue(coordinator.tryAcquire())
        coordinator.release()

        assertFalse(coordinator.isInFlight())
        assertTrue(coordinator.tryAcquire())
    }

    @Test
    fun `launch exception releases guard and does not mark review as asked`() {
        val coordinator = ReviewLaunchCoordinator()
        var reviewAsked = false

        assertTrue(coordinator.tryAcquire())
        // Mismo camino que MainActivity cuando launchReviewFlow lanza: onFailure libera sin marcar asked.
        runCatching { throw IllegalStateException("launchReviewFlow failed") }
            .onFailure { coordinator.release() }
            .onSuccess { reviewAsked = true }

        assertFalse(reviewAsked)
        assertFalse(coordinator.isInFlight())
        // Una próxima elegibilidad puede volver a intentarlo.
        assertTrue(coordinator.tryAcquire())
    }

    @Test
    fun `suppression blocks re-entry until eligibility clears`() {
        val coordinator = ReviewLaunchCoordinator()

        coordinator.suppressUntilEligibilityClears()
        assertFalse(coordinator.tryAcquire())
        assertTrue(coordinator.isSuppressed())

        coordinator.clearSuppression()
        assertFalse(coordinator.isSuppressed())
        assertTrue(coordinator.tryAcquire())
    }

    @Test
    fun `separate coordinators do not share state`() {
        val first = ReviewLaunchCoordinator()
        val second = ReviewLaunchCoordinator()

        assertTrue(first.tryAcquire())
        assertTrue(second.tryAcquire())
    }

    @Test
    fun `process singleton blocks re-entry like a recreated activity`() {
        val process = ReviewLaunchCoordinator.process
        try {
            assertTrue(process.tryAcquire())
            assertFalse(process.tryAcquire())
        } finally {
            process.release()
        }
    }
}
