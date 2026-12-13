package com.gastos.review

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Guard de **ámbito de proceso** para la petición de In-App Review.
 *
 * El estado no puede vivir en la `MainActivity`: el manifest no fija `configChanges`, así que una
 * rotación destruye y recrea la activity. La nueva instancia podría lanzar una segunda petición
 * antes de que se persistiera el nuevo ciclo. Al ser un singleton de proceso, la recreación
 * comparte el mismo flag.
 *
 * - [tryAcquire] devuelve `true` solo la primera vez y nunca mientras [isSuppressed].
 * - [release] se llama **siempre** al terminar la petición (haya mostrado el flujo, fallado o
 *   persistido el ciclo nuevo). Nunca se queda tomado para siempre.
 * - [suppressUntilEligibilityClears] cubre el fallo al persistir el ciclo: libera el guard pero
 *   impide relanzar en la misma ventana de elegibilidad, incluso tras rotar. Se limpia cuando la
 *   elegibilidad emite `false` o un `markReviewAsked()` posterior tiene éxito.
 */
class ReviewLaunchCoordinator {

    private val inFlight = AtomicBoolean(false)
    private val suppressed = AtomicBoolean(false)

    fun tryAcquire(): Boolean =
        !suppressed.get() && inFlight.compareAndSet(false, true)

    fun release() {
        inFlight.set(false)
    }

    fun suppressUntilEligibilityClears() {
        suppressed.set(true)
    }

    fun clearSuppression() {
        suppressed.set(false)
    }

    fun isSuppressed(): Boolean = suppressed.get()

    fun isInFlight(): Boolean = inFlight.get()

    companion object {
        /** Instancia única compartida por todas las activities del proceso. */
        val process: ReviewLaunchCoordinator = ReviewLaunchCoordinator()
    }
}
