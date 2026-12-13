package com.gastos.review

import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.Executor

/** Ámbito de proceso: la persistencia debe sobrevivir a la rotación que destruye la activity. */
private val reviewProcessScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/**
 * Cableado testeable entre `launchReviewFlow` y [ReviewLaunchCoordinator].
 *
 * `launchReviewFlow` devuelve un `Task` que puede fallar **de forma asíncrona**: no basta con
 * envolver la llamada en `runCatching`, porque la excepción nunca llega a lanzarse en ese punto.
 *
 * El guard se libera en `finally`, **después** de persistir el ciclo nuevo con `markAsked()`. Si se
 * liberara antes, una recreación de la activity podría lanzar otra petición; si no se liberara
 * nunca, un proceso de larga vida no volvería a pedir la reseña tras los 60 días.
 *
 * [scope] sobrevive a la rotación (ámbito de proceso por defecto), para que la persistencia no se
 * cancele al destruirse la activity que lanzó el flujo.
 */
class ReviewLaunchHandler(
    private val coordinator: ReviewLaunchCoordinator,
    private val scope: CoroutineScope = reviewProcessScope,
    private val callbackExecutor: Executor = Executor { it.run() }
) {

    /**
     * @param launchAction llamada a `ReviewManager.launchReviewFlow(...)`.
     * @param markAsked persiste el nuevo ciclo; se invoca solo si el `Task` terminó correctamente.
     *   El guard se libera siempre al acabar, incluso si la persistencia falla.
     */
    fun launch(launchAction: () -> Task<Void>, markAsked: suspend () -> Unit) {
        val launch = try {
            launchAction()
        } catch (_: Throwable) {
            // Fallo síncrono: la reseña no llegó a mostrarse.
            coordinator.release()
            return
        }

        launch.addOnCompleteListener(callbackExecutor) { completed ->
            scope.launch {
                try {
                    if (completed.isSuccessful) {
                        val persisted = runCatching { markAsked() }.isSuccess
                        if (persisted) {
                            coordinator.clearSuppression()
                        } else {
                            // El timestamp no se guardó: no relanzar en esta misma elegibilidad.
                            coordinator.suppressUntilEligibilityClears()
                        }
                    }
                } finally {
                    coordinator.release()
                }
            }
        }
    }
}
