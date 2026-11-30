package com.gastos.data.review

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gastos.domain.review.InAppReviewPolicy
import com.gastos.domain.review.InAppReviewTracker
import com.gastos.domain.review.ReviewEligibilityState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.reviewDataStore: DataStore<Preferences> by preferencesDataStore(name = "finai_review_state")

@Singleton
class DataStoreInAppReviewTracker internal constructor(
    private val dataStore: DataStore<Preferences>
) : InAppReviewTracker {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context.reviewDataStore)

    private object Keys {
        val ASKED = booleanPreferencesKey("review_asked")
        val FIRST_EXPORT_COMPLETED = booleanPreferencesKey("first_export_completed")
        val ENTRY_DAYS = stringSetPreferencesKey("distinct_entry_days")
    }

    override val isEligibleForReview: Flow<Boolean> = dataStore.data.map { prefs ->
        InAppReviewPolicy.isEligible(prefs.toState())
    }

    override suspend fun recordExportCompleted() {
        dataStore.edit { prefs ->
            prefs[Keys.FIRST_EXPORT_COMPLETED] = true
        }
    }

    override suspend fun recordEntryCreated(epochDay: Long) {
        dataStore.edit { prefs ->
            val current = prefs[Keys.ENTRY_DAYS] ?: emptySet()
            val dayToken = epochDay.toString()
            if (dayToken !in current && current.size < InAppReviewPolicy.MIN_DISTINCT_ENTRY_DAYS) {
                prefs[Keys.ENTRY_DAYS] = current + dayToken
            }
        }
    }

    override suspend fun isEligibleNow(): Boolean =
        InAppReviewPolicy.isEligible(dataStore.data.first().toState())

    override suspend fun markReviewAsked() {
        dataStore.edit { prefs ->
            prefs[Keys.ASKED] = true
        }
    }

    private fun Preferences.toState(): ReviewEligibilityState = ReviewEligibilityState(
        alreadyAsked = this[Keys.ASKED] ?: false,
        hasCompletedFirstExport = this[Keys.FIRST_EXPORT_COMPLETED] ?: false,
        distinctEntryDaysCount = (this[Keys.ENTRY_DAYS] ?: emptySet()).size
    )
}
