package com.gastos.review

import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewMomentLauncherTest {

    private fun launcher(): Triple<ReviewLaunchCoordinator, ReviewShowGateState, ReviewMomentLauncher> {
        val coordinator = ReviewLaunchCoordinator()
        val gateState = ReviewShowGateState()
        val handler = ReviewLaunchHandler(coordinator, CoroutineScope(Dispatchers.Unconfined))
        return Triple(coordinator, gateState, ReviewMomentLauncher(coordinator, gateState, handler))
    }

    private fun canShow(
        route: String? = "dashboard",
        overlayVisible: Boolean = false
    ) = ReviewShowGate.canShow(
        route = route,
        isResumed = true,
        isLoading = false,
        onboardingSeen = true,
        profileSelected = true,
        overlayVisible = overlayVisible
    )

    @Test
    fun `screen change during async request releases guard without launching or marking`() {
        val (coordinator, gateState, launcher) = launcher()
        var launched = false
        var asked = false
        gateState.update(canShow(route = "dashboard"))
        assertTrue(coordinator.tryAcquire())

        // Mientras requestReviewFlow() está en curso, el usuario entra a editar un gasto.
        gateState.update(canShow(route = "edit_invoice/{invoiceId}?date={date}"))

        launcher.onRequestCompleted(
            successful = true,
            launchReview = { launched = true; Tasks.forResult<Void>(null) },
            markAsked = { asked = true }
        )

        assertFalse(launched)
        assertFalse(asked)
        assertFalse(coordinator.isInFlight())
        assertFalse(coordinator.isSuppressed())
        assertTrue(coordinator.tryAcquire())
    }

    @Test
    fun `opening an internal settings or backup dialog during async request blocks launch`() {
        val (coordinator, gateState, launcher) = launcher()
        var launched = false
        var asked = false
        gateState.update(canShow(route = "settings"))
        assertTrue(coordinator.tryAcquire())

        gateState.update(
            canShow(
                route = "settings",
                overlayVisible = isReviewOverlayVisible(
                    showExportSheet = false,
                    showAddMovement = false,
                    activeFirstSave = false,
                    jitTrigger = false,
                    pendingProfileMode = false,
                    pendingRestore = false,
                    showPostExportPaywall = false,
                    screenDialogOpen = true
                )
            )
        )

        launcher.onRequestCompleted(
            successful = true,
            launchReview = { launched = true; Tasks.forResult<Void>(null) },
            markAsked = { asked = true }
        )

        assertFalse(launched)
        assertFalse(asked)
        assertFalse(coordinator.isInFlight())
        assertFalse(coordinator.isSuppressed())

        gateState.update(canShow(route = "backup/{section}", overlayVisible = true))
        assertTrue(coordinator.tryAcquire())
        launcher.onRequestCompleted(
            successful = true,
            launchReview = { launched = true; Tasks.forResult<Void>(null) },
            markAsked = { asked = true }
        )
        assertFalse(launched)
        assertFalse(asked)
        assertFalse(coordinator.isInFlight())
    }

    @Test
    fun `unsuccessful request releases guard without launching or marking`() {
        val (coordinator, gateState, launcher) = launcher()
        var launched = false
        var asked = false
        gateState.update(canShow())
        assertTrue(coordinator.tryAcquire())

        launcher.onRequestCompleted(
            successful = false,
            launchReview = { launched = true; Tasks.forResult<Void>(null) },
            markAsked = { asked = true }
        )

        assertFalse(launched)
        assertFalse(asked)
        assertFalse(coordinator.isInFlight())
        assertFalse(coordinator.isSuppressed())
    }

    @Test
    fun `still safe screen launches and marks the review after the async request`() {
        val (coordinator, gateState, launcher) = launcher()
        var launched = false
        var asked = false
        gateState.update(canShow(route = "dashboard"))
        assertTrue(coordinator.tryAcquire())

        launcher.onRequestCompleted(
            successful = true,
            launchReview = { launched = true; Tasks.forResult<Void>(null) },
            markAsked = { asked = true }
        )

        assertTrue(launched)
        assertTrue(asked)
        assertFalse(coordinator.isInFlight())
        assertFalse(coordinator.isSuppressed())
    }

    @Test
    fun `asynchronously failed launch task does not mark asked and releases guard`() {
        val (coordinator, gateState, launcher) = launcher()
        var launched = false
        var asked = false
        gateState.update(canShow())
        assertTrue(coordinator.tryAcquire())

        launcher.onRequestCompleted(
            successful = true,
            launchReview = { launched = true; Tasks.forException<Void>(IllegalStateException("launch failed")) },
            markAsked = { asked = true }
        )

        assertTrue(launched)
        assertFalse(asked)
        assertFalse(coordinator.isInFlight())
    }

    @Test
    fun `backgrounding while the async request is in flight releases guard without launching or marking`() {
        val coordinator = ReviewLaunchCoordinator()
        val gateState = ReviewShowGateState()
        var resumed = true
        val handler = ReviewLaunchHandler(coordinator, CoroutineScope(Dispatchers.Unconfined))
        val launcher = ReviewMomentLauncher(
            coordinator = coordinator,
            gateState = gateState,
            handler = handler,
            isResumedNow = { resumed }
        )
        var launched = false
        var asked = false
        gateState.update(canShow(route = "dashboard"))
        assertTrue(coordinator.tryAcquire())

        // El usuario pulsa Inicio con requestReviewFlow() aún en vuelo: la puerta todavía dice
        // «seguro» porque la recomposición no ha llegado, pero la activity ya no está reanudada.
        resumed = false
        launcher.onRequestCompleted(
            successful = true,
            launchReview = { launched = true; Tasks.forResult<Void>(null) },
            markAsked = { asked = true }
        )

        assertFalse(launched)
        assertFalse(asked)
        assertFalse(coordinator.isInFlight())
        assertFalse(coordinator.isSuppressed())

        // Al volver a primer plano la elegibilidad sigue intacta y se puede reintentar.
        resumed = true
        assertTrue(coordinator.tryAcquire())
        launcher.onRequestCompleted(
            successful = true,
            launchReview = { launched = true; Tasks.forResult<Void>(null) },
            markAsked = { asked = true }
        )
        assertTrue(launched)
        assertTrue(asked)
        assertFalse(coordinator.isInFlight())
    }

    @Test
    fun `gate state starts closed and follows the last update`() {
        val gateState = ReviewShowGateState()
        assertFalse(gateState.canShowNow())
        gateState.update(true)
        assertTrue(gateState.canShowNow())
        gateState.update(false)
        assertFalse(gateState.canShowNow())
    }
}
