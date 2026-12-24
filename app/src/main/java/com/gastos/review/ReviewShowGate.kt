package com.gastos.review

import com.google.android.gms.tasks.Task

/**
 * Resume si hay algún overlay o diálogo abierto que deba bloquear la reseña. Incluye los
 * diálogos internos de Ajustes y Datos, que viven dentro de esas pantallas y no en MainActivity.
 */
fun isReviewOverlayVisible(
    showExportSheet: Boolean,
    showAddMovement: Boolean,
    activeFirstSave: Boolean,
    jitTrigger: Boolean,
    pendingProfileMode: Boolean,
    pendingRestore: Boolean,
    showPostExportPaywall: Boolean,
    screenDialogOpen: Boolean,
    widgetJitOpen: Boolean = false,
    widgetPromoVisible: Boolean = false
): Boolean =
    showExportSheet ||
        showAddMovement ||
        activeFirstSave ||
        jitTrigger ||
        pendingProfileMode ||
        pendingRestore ||
        showPostExportPaywall ||
        screenDialogOpen ||
        widgetJitOpen ||
        widgetPromoVisible

/**
 * Último resultado de [ReviewShowGate.canShow] compartido entre la composición y
 * `MainActivity`. `requestReviewFlow()` es asíncrono: al llegar el callback se vuelve a consultar
 * para no lanzar el flujo si el usuario cambió de pantalla o abrió un diálogo mientras tanto.
 */
class ReviewShowGateState {
    @Volatile
    private var safe: Boolean = false

    fun update(canShow: Boolean) {
        safe = canShow
    }

    fun canShowNow(): Boolean = safe
}

/**
 * Resuelve el callback asíncrono de `ReviewManager.requestReviewFlow()`.
 *
 * Si la petición falló, la app dejó de estar en primer plano o la pantalla dejó de ser segura
 * durante la espera, libera el guard de [ReviewLaunchCoordinator] sin llamar a `launchReviewFlow`
 * ni marcar la reseña como pedida. [isResumedNow] se consulta en el momento exacto del callback:
 * la puerta se actualiza al recomponer y puede ir un fotograma por detrás de una pausa.
 */
class ReviewMomentLauncher(
    private val coordinator: ReviewLaunchCoordinator,
    private val gateState: ReviewShowGateState,
    private val handler: ReviewLaunchHandler,
    private val isResumedNow: () -> Boolean = { true }
) {
    fun onRequestCompleted(
        successful: Boolean,
        launchReview: () -> Task<Void>,
        markAsked: suspend () -> Unit
    ) {
        if (!successful || !isResumedNow() || !gateState.canShowNow()) {
            coordinator.release()
            return
        }
        handler.launch(launchAction = launchReview, markAsked = markAsked)
    }
}

/**
 * Puerta de presentación de la reseña in-app: además de la elegibilidad persistida, exige que la
 * app esté en una pantalla de aterrizaje estable y sin hojas/diálogos abiertos. Así el aviso no
 * interrumpe el onboarding, la edición de un movimiento, el paywall/Premium, el chat ni un flujo
 * modal a medias.
 */
object ReviewShowGate {

    /** Rutas donde ya se ha completado una tarea y es seguro mostrar el flujo nativo de Play. */
    private val SAFE_ROUTES = setOf(
        "dashboard",
        "invoices",
        "incomes",
        "movements",
        "statistics",
        "quarter_detail",
        "settings",
        "settings/{section}",
        "backup",
        "backup/{section}"
    )

    fun canShow(
        route: String?,
        isResumed: Boolean,
        isLoading: Boolean,
        onboardingSeen: Boolean,
        profileSelected: Boolean,
        overlayVisible: Boolean
    ): Boolean =
        isResumed &&
            !isLoading &&
            onboardingSeen &&
            profileSelected &&
            !overlayVisible &&
            route in SAFE_ROUTES
}
