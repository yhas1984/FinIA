package com.gastos.review

import com.google.android.gms.tasks.Task
import java.util.concurrent.Executor

/**
 * Cableado testeable entre `launchReviewFlow` y [ReviewLaunchCoordinator].
 *
 * `launchReviewFlow` devuelve un `Task` que puede fallar **de forma asíncrona**: no basta con
 * envolver la llamada en `runCatching`, porque la excepción nunca llega a lanzarse en ese punto.
 * El handler solo da la reseña por pedida cuando el `Task` termina con `isSuccessful == true`; en
 * cualquier otro caso libera el guard para permitir un intento en una próxima elegibilidad.
 */
class ReviewLaunchHandler(
    private val coordinator: ReviewLaunchCoordinator,
    private val callbackExecutor: Executor = Executor { it.run() }
) {

    /**
     * @param launchAction llamada a `ReviewManager.launchReviewFlow(...)`.
     * @param onMarkAsked se invoca solo si el `Task` de lanzamiento termina correctamente.
     */
    fun launch(launchAction: () -> Task<Void>, onMarkAsked: () -> Unit) {
        val launch = try {
            launchAction()
        } catch (_: Throwable) {
            // Fallo síncrono: la reseña no llegó a mostrarse.
            coordinator.release()
            return
        }

        launch.addOnCompleteListener(callbackExecutor) { completed ->
            if (completed.isSuccessful) {
                onMarkAsked()
            } else {
                coordinator.release()
            }
        }
    }
}
