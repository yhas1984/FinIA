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
 * - [tryAcquire] devuelve `true` solo la primera vez; el resto se descarta.
 * - [release] se llama **siempre** al terminar la petición (haya mostrado el flujo, fallado o
 *   persistido el ciclo nuevo). Nunca se queda tomado para siempre: una instalación con un proceso
 *   de larga vida debe poder pedir la reseña otra vez tras la espera de 60 días.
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
