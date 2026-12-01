package com.gastos.domain.review

import kotlinx.coroutines.flow.Flow

data class ReviewEligibilityState(
    val alreadyAsked: Boolean,
    val hasCompletedFirstExport: Boolean,
    val distinctEntryDaysCount: Int
)

/**
 * Política de disparo de Google Play In-App Review API:
 * - Se pide una sola vez por instalación ([ReviewEligibilityState.alreadyAsked]).
 * - Se dispara únicamente tras:
 *   1) Completar la primera exportación CSV/PDF, o
 *   2) Alcanzar el 5.º registro en días distintos.
 * - Nunca en el onboarding ni tras pedir la clave de Gemini.
 */
object InAppReviewPolicy {

    const val MIN_DISTINCT_ENTRY_DAYS: Int = 5

    fun isEligible(state: ReviewEligibilityState): Boolean {
        if (state.alreadyAsked) return false
        return state.hasCompletedFirstExport ||
            state.distinctEntryDaysCount >= MIN_DISTINCT_ENTRY_DAYS
    }
}

interface InAppReviewTracker {
    val isEligibleForReview: Flow<Boolean>

    suspend fun recordExportCompleted()

    suspend fun recordEntryCreated(epochDay: Long)

    suspend fun isEligibleNow(): Boolean

    suspend fun markReviewAsked()
}
