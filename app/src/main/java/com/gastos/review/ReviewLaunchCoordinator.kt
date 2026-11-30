package com.gastos.review

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Guard de **ámbito de proceso** para la petición de In-App Review.
 *
 * El estado no puede vivir en la `MainActivity`: el manifest no fija `configChanges`, así que una
 * rotación destruye y recrea la activity. La nueva instancia vería `review_asked` aún en `false`
 * (se escribe al terminar `launchReviewFlow`) y podría lanzar una segunda petición. Al ser un
 * singleton de proceso, la recreación comparte el mismo flag.
 *
 * - [tryAcquire] devuelve `true` solo la primera vez; el resto se descarta.
 * - [release] se llama únicamente si la petición **no llegó a lanzarse** (sin Play Store, error de
 *   `requestReviewFlow`), para permitir un intento posterior en otra sesión buena.
 * - Si el flujo se lanza, el flag se mantiene tomado: `markReviewAsked()` hará que la elegibilidad
 *   pase a `false` y no se repita.
 */
class ReviewLaunchCoordinator {

    private val inFlight = AtomicBoolean(false)

    fun tryAcquire(): Boolean = inFlight.compareAndSet(false, true)

    fun release() {
        inFlight.set(false)
    }

    fun isInFlight(): Boolean = inFlight.get()

    companion object {
        /** Instancia única compartida por todas las activities del proceso. */
        val process: ReviewLaunchCoordinator = ReviewLaunchCoordinator()
    }
}
