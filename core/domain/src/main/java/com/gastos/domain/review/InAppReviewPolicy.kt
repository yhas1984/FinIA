package com.gastos.domain.review

import kotlinx.coroutines.flow.Flow

/**
 * Estado persistido para decidir si toca pedir la reseña.
 *
 * - [lastReviewAskedAtMs] es `null` mientras no se haya pedido nunca. A partir de la primera
 *   petición marca el inicio del periodo de espera ([InAppReviewPolicy.REVIEW_COOLDOWN_DAYS]).
 * - Los contadores sin prefijo (`hasCompletedFirstExport`, `distinctEntryDaysCount`,
 *   `savedEntriesCount`) son los del primer disparo y se conservan por compatibilidad con
 *   instalaciones antiguas.
 * - Los contadores de ciclo (`hasCompletedCycleExport`, `cycleDistinctEntryDaysCount`,
 *   `cycleSavedEntriesCount`) miden la actividad **posterior** a la última petición y se reinician
 *   al pedir la reseña.
 */
data class ReviewEligibilityState(
    val hasCompletedFirstExport: Boolean = false,
    val distinctEntryDaysCount: Int = 0,
    val savedEntriesCount: Int = 0,
    val lastReviewAskedAtMs: Long? = null,
    val nowMs: Long = 0L,
    val hasCompletedCycleExport: Boolean = false,
    val cycleDistinctEntryDaysCount: Int = 0,
    val cycleSavedEntriesCount: Int = 0
)

/**
 * Política de disparo de Google Play In-App Review API:
 * - Primera petición: tras la primera exportación/copia real, tras guardar
 *   [MIN_SAVED_ENTRIES] movimientos (aunque sean del mismo día), o al alcanzar
 *   [MIN_DISTINCT_ENTRY_DAYS] días distintos con registros.
 * - Repetición periódica: nunca antes de [REVIEW_COOLDOWN_DAYS] desde la última petición, y solo
 *   si hay actividad real nueva desde ella: exportación/copia real nueva,
 *   [MIN_SAVED_ENTRIES] movimientos nuevos o [MIN_REPEAT_DISTINCT_ENTRY_DAYS] días distintos con
 *   movimientos.
 * - Nunca en el onboarding ni tras pedir la clave de Gemini.
 * - Sin diálogo previo de «¿te gusta la app?»: Play prohíbe inducir la reseña.
 */
object InAppReviewPolicy {

    const val MIN_DISTINCT_ENTRY_DAYS: Int = 5
    const val MIN_REPEAT_DISTINCT_ENTRY_DAYS: Int = 3
    const val MIN_SAVED_ENTRIES: Int = 3
    const val REVIEW_COOLDOWN_DAYS: Int = 60

    /** Milisegundos de un día; la espera se mide en milisegundos para no depender de zonas horarias. */
    const val MILLIS_PER_DAY: Long = 24L * 60L * 60L * 1000L

    fun isEligible(state: ReviewEligibilityState): Boolean {
        val lastAskedAt = state.lastReviewAskedAtMs
            ?: return state.hasCompletedFirstExport ||
                state.distinctEntryDaysCount >= MIN_DISTINCT_ENTRY_DAYS ||
                state.savedEntriesCount >= MIN_SAVED_ENTRIES

        // Reloj hacia atrás: un timestamp futuro no debe bloquear años ni disparar de inmediato.
        if (lastAskedAt > state.nowMs) return false
        val cooldownElapsed =
            state.nowMs - lastAskedAt >= REVIEW_COOLDOWN_DAYS * MILLIS_PER_DAY
        if (!cooldownElapsed) return false

        return state.hasCompletedCycleExport ||
            state.cycleDistinctEntryDaysCount >= MIN_REPEAT_DISTINCT_ENTRY_DAYS ||
            state.cycleSavedEntriesCount >= MIN_SAVED_ENTRIES
    }
}

interface InAppReviewTracker {
    val isEligibleForReview: Flow<Boolean>

    suspend fun recordExportCompleted()

    suspend fun recordEntryCreated(epochDay: Long)

    suspend fun isEligibleNow(): Boolean

    /** Persiste la petición y arranca un ciclo nuevo de espera y actividad. */
    suspend fun markReviewAsked()
}
