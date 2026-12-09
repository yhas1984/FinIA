package com.gastos.review

/**
 * Traduce una emisión del Flow persistido de elegibilidad al estado que consume la UI.
 *
 * `collectAsStateWithLifecycle` arranca con `null` mientras DataStore aún no ha leído nada. Una
 * composición recreada (rotación, recreación de la activity) empieza exactamente así, y ese `null`
 * **no** es una emisión real: no debe limpiar la supresión que dejó un fallo de
 * `markReviewAsked()`, o la reseña se relanzaría en la misma ventana de elegibilidad.
 *
 * Solo una emisión persistida `false` cierra la ventana y rearma el guard. Una emisión `true`
 * mantiene la supresión intacta para que la recreación no relance la petición.
 */
class ReviewEligibilityGate(private val coordinator: ReviewLaunchCoordinator) {

    /**
     * @param eligible valor emitido por `isEligibleForReview`, o `null` si aún no hay lectura.
     * @return `null` mientras no haya lectura real; en otro caso, el valor aplicado.
     */
    fun accept(eligible: Boolean?): Boolean? {
        if (eligible == null) return null
        if (!eligible) coordinator.clearSuppression()
        return eligible
    }
}
