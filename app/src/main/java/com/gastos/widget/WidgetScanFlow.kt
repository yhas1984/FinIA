package com.gastos.widget

import com.gastos.common.scan.QuickScanAction

/** Fase de la petición lanzada desde el widget. */
enum class WidgetScanPhase {
    /** Recién recibida; aún no se ha decidido si hay acceso o toca el JIT. */
    PENDING,
    /** Sin acceso a IA: se muestra el AiJitSheet(trigger=SCAN) de esta petición. */
    NEEDS_JIT,
    /** El usuario salió a planes o a configurar su clave; se espera al volver con acceso. */
    WAITING_ACCESS
}

/**
 * Petición pendiente del widget. [setupVisited] evita confundir el primer frame (antes de que
 * Navigation actualice la ruta) con un regreso sin acceso.
 */
data class WidgetScanFlowState(
    val action: QuickScanAction? = null,
    val phase: WidgetScanPhase = WidgetScanPhase.PENDING,
    val setupVisited: Boolean = false
) {
    val isActive: Boolean get() = action != null
}

enum class WidgetScanDecision {
    NONE,
    WAIT,
    OPEN_CHAT,
    SHOW_JIT,
    DISMISS
}

data class WidgetScanReconcileResult(
    val state: WidgetScanFlowState,
    val decision: WidgetScanDecision
)

/**
 * Máquina de estados pura de la petición del widget. Se testea sin Android ni Compose.
 * El consumo se hace antes de lanzar el flujo externo para que una rotación no lo repita.
 */
object WidgetScanFlow {
    val EMPTY = WidgetScanFlowState()

    fun receive(current: WidgetScanFlowState, incoming: QuickScanAction?): WidgetScanFlowState =
        if (incoming == null) current
        else WidgetScanFlowState(action = incoming, phase = WidgetScanPhase.PENDING, setupVisited = false)

    fun consume(current: WidgetScanFlowState, action: QuickScanAction): WidgetScanFlowState =
        if (current.action == action) EMPTY else current

    fun clear(@Suppress("UNUSED_PARAMETER") current: WidgetScanFlowState): WidgetScanFlowState = EMPTY

    fun waitingForAccess(current: WidgetScanFlowState): WidgetScanFlowState =
        if (!current.isActive) current
        else current.copy(phase = WidgetScanPhase.WAITING_ACCESS, setupVisited = false)

    /**
     * Decide el siguiente paso según el estado persistido, la carga de ajustes, el perfil y el
     * acceso a IA (misma regla HomeAiAccess que el resto de entradas).
     */
    fun reconcile(
        state: WidgetScanFlowState,
        settingsLoading: Boolean,
        profileSelected: Boolean,
        hasAiAccess: Boolean,
        isSetupScreen: Boolean
    ): WidgetScanReconcileResult {
        val action = state.action ?: return WidgetScanReconcileResult(EMPTY, WidgetScanDecision.NONE)
        if (settingsLoading || !profileSelected) {
            return WidgetScanReconcileResult(state, WidgetScanDecision.WAIT)
        }
        if (hasAiAccess) {
            return WidgetScanReconcileResult(state, WidgetScanDecision.OPEN_CHAT)
        }
        return when (state.phase) {
            WidgetScanPhase.PENDING -> WidgetScanReconcileResult(
                state.copy(phase = WidgetScanPhase.NEEDS_JIT, setupVisited = false),
                WidgetScanDecision.SHOW_JIT
            )
            WidgetScanPhase.NEEDS_JIT -> WidgetScanReconcileResult(state, WidgetScanDecision.SHOW_JIT)
            WidgetScanPhase.WAITING_ACCESS -> when {
                isSetupScreen -> WidgetScanReconcileResult(
                    state.copy(setupVisited = true),
                    WidgetScanDecision.WAIT
                )
                state.setupVisited -> WidgetScanReconcileResult(EMPTY, WidgetScanDecision.DISMISS)
                else -> WidgetScanReconcileResult(state, WidgetScanDecision.WAIT)
            }
        }
    }

    /** Restaura la petición tras rotación o recreación; valores desconocidos no reviven nada. */
    fun restore(actionName: String?, phaseName: String?, setupVisited: Boolean): WidgetScanFlowState {
        if (actionName == null) return EMPTY
        val action = runCatching { QuickScanAction.valueOf(actionName) }.getOrNull() ?: return EMPTY
        val phase = runCatching { WidgetScanPhase.valueOf(phaseName.orEmpty()) }
            .getOrDefault(WidgetScanPhase.PENDING)
        return WidgetScanFlowState(
            action = action,
            phase = phase,
            setupVisited = setupVisited && phase == WidgetScanPhase.WAITING_ACCESS
        )
    }

    /** Pantallas a las que el JIT del widget envía para conseguir acceso. */
    fun isAccessSetupScreen(route: String?, section: String?): Boolean = when (route) {
        "premium", "premium?focus={focus}" -> true
        "settings/{section}" -> section == "GEMINI"
        else -> false
    }
}
