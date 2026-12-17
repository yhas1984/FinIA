package com.gastos.widget

import com.gastos.common.scan.QuickScanAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetScanFlowTest {

    private val cameraPending = WidgetScanFlowState(action = QuickScanAction.CAMERA, phase = WidgetScanPhase.PENDING)

    @Test
    fun `waits while settings load or onboarding has no profile and keeps request`() {
        val loading = WidgetScanFlow.reconcile(
            state = cameraPending,
            settingsLoading = true,
            profileSelected = false,
            hasAiAccess = false,
            isSetupScreen = false
        )
        assertEquals(WidgetScanDecision.WAIT, loading.decision)
        assertEquals(cameraPending, loading.state)

        val onboarding = WidgetScanFlow.reconcile(
            state = cameraPending,
            settingsLoading = false,
            profileSelected = false,
            hasAiAccess = true,
            isSetupScreen = false
        )
        assertEquals(WidgetScanDecision.WAIT, onboarding.decision)
        assertEquals(cameraPending, onboarding.state)
    }

    @Test
    fun `with access requests chat and consumes only the matching action once`() {
        val ready = WidgetScanFlow.reconcile(
            state = cameraPending,
            settingsLoading = false,
            profileSelected = true,
            hasAiAccess = true,
            isSetupScreen = false
        )
        assertEquals(WidgetScanDecision.OPEN_CHAT, ready.decision)
        assertEquals(cameraPending, ready.state)

        // Consumir antes de lanzar evita relanzar tras rotación o recreación.
        val consumed = WidgetScanFlow.consume(ready.state, QuickScanAction.CAMERA)
        assertEquals(WidgetScanFlow.EMPTY, consumed)
        assertEquals(
            WidgetScanDecision.NONE,
            WidgetScanFlow.reconcile(consumed, false, true, true, false).decision
        )
        // Un callback tardío de otra acción no limpia una petición nueva.
        assertEquals(cameraPending, WidgetScanFlow.consume(cameraPending, QuickScanAction.DOCUMENT))
    }

    @Test
    fun `without access shows JIT and keeps request while waiting for access`() {
        val jit = WidgetScanFlow.reconcile(
            state = cameraPending,
            settingsLoading = false,
            profileSelected = true,
            hasAiAccess = false,
            isSetupScreen = false
        )
        assertEquals(WidgetScanDecision.SHOW_JIT, jit.decision)
        assertEquals(WidgetScanPhase.NEEDS_JIT, jit.state.phase)
        assertEquals(QuickScanAction.CAMERA, jit.state.action)

        val waiting = WidgetScanFlow.waitingForAccess(jit.state)
        assertEquals(WidgetScanPhase.WAITING_ACCESS, waiting.phase)
        assertFalse(waiting.setupVisited)

        // Sigue esperando en Ajustes → IA o en planes; no reabre el JIT.
        val setup = WidgetScanFlow.reconcile(waiting, false, true, false, isSetupScreen = true)
        assertEquals(WidgetScanDecision.WAIT, setup.decision)
        assertTrue(setup.state.setupVisited)

        // Al volver con suscripción o clave guardada, continúa automáticamente una sola vez.
        val withAccess = WidgetScanFlow.reconcile(setup.state, false, true, true, isSetupScreen = true)
        assertEquals(WidgetScanDecision.OPEN_CHAT, withAccess.decision)
        assertEquals(QuickScanAction.CAMERA, withAccess.state.action)
        assertEquals(WidgetScanFlow.EMPTY, WidgetScanFlow.consume(withAccess.state, QuickScanAction.CAMERA))
        assertEquals(
            WidgetScanDecision.NONE,
            WidgetScanFlow.reconcile(WidgetScanFlow.EMPTY, false, true, true, true).decision
        )
    }

    @Test
    fun `returning from setup without access clears the request instead of reopening JIT`() {
        val waiting = WidgetScanFlow.waitingForAccess(
            cameraPending.copy(phase = WidgetScanPhase.NEEDS_JIT)
        )
        // Primer frame antes de que Navigation actualice la ruta: no se descarta.
        val beforeNav = WidgetScanFlow.reconcile(waiting, false, true, false, isSetupScreen = false)
        assertEquals(WidgetScanDecision.WAIT, beforeNav.decision)
        assertEquals(QuickScanAction.CAMERA, beforeNav.state.action)

        val onSetup = WidgetScanFlow.reconcile(beforeNav.state, false, true, false, isSetupScreen = true)
        assertTrue(onSetup.state.setupVisited)

        val returned = WidgetScanFlow.reconcile(onSetup.state, false, true, false, isSetupScreen = false)
        assertEquals(WidgetScanDecision.DISMISS, returned.decision)
        assertFalse(returned.state.isActive)
    }

    @Test
    fun `manual fallback and dismissal clear pending request`() {
        val active = WidgetScanFlowState(action = QuickScanAction.DOCUMENT, phase = WidgetScanPhase.NEEDS_JIT)
        assertEquals(WidgetScanFlow.EMPTY, WidgetScanFlow.clear(active))
        assertEquals(WidgetScanFlow.EMPTY, WidgetScanFlow.waitingForAccess(WidgetScanFlow.EMPTY))
    }

    @Test
    fun `access setup screens detect only premium and Gemini settings`() {
        assertTrue(WidgetScanFlow.isAccessSetupScreen("premium", null))
        assertTrue(WidgetScanFlow.isAccessSetupScreen("premium?focus={focus}", null))
        assertTrue(WidgetScanFlow.isAccessSetupScreen("settings/{section}", "GEMINI"))
        assertFalse(WidgetScanFlow.isAccessSetupScreen("settings/{section}", "ACCOUNT"))
        assertFalse(WidgetScanFlow.isAccessSetupScreen("settings", null))
        assertFalse(WidgetScanFlow.isAccessSetupScreen("dashboard", null))
        assertFalse(WidgetScanFlow.isAccessSetupScreen(null, null))
    }

    @Test
    fun `restores saved request across rotation and ignores corrupt state`() {
        val saved = WidgetScanFlowState(
            action = QuickScanAction.DOCUMENT,
            phase = WidgetScanPhase.WAITING_ACCESS,
            setupVisited = true
        )
        assertEquals(
            saved,
            WidgetScanFlow.restore(
                actionName = "DOCUMENT",
                phaseName = "WAITING_ACCESS",
                setupVisited = true
            )
        )
        assertEquals(WidgetScanFlow.EMPTY, WidgetScanFlow.restore(null, "WAITING_ACCESS", true))
        assertEquals(WidgetScanFlow.EMPTY, WidgetScanFlow.restore("UNKNOWN", "WAITING_ACCESS", true))
        val pending = WidgetScanFlow.restore("CAMERA", "BROKEN", true)
        assertEquals(QuickScanAction.CAMERA, pending.action)
        assertEquals(WidgetScanPhase.PENDING, pending.phase)
        assertFalse(pending.setupVisited)
    }
}
