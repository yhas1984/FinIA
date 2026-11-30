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
import kotlinx.coroutines.flow.onStart
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

private val Context.reviewDataStore: DataStore<Preferences> by preferencesDataStore(name = "finai_review_state")

/** Nombres usados por [com.gastos.feature.chatbot.ReviewPrompt] en versiones anteriores. */
private const val LEGACY_REVIEW_PREFS = "finai_review"
private const val LEGACY_REVIEW_ASKED_KEY = "asked"

@Singleton
class DataStoreInAppReviewTracker internal constructor(
    private val dataStore: DataStore<Preferences>,
    /** `true` si una versión anterior ya pidió la reseña desde el chat (SharedPreferences "finai_review"). */
    private val legacyReviewAsked: () -> Boolean = { false }
) : InAppReviewTracker {

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        context.reviewDataStore,
        legacyReviewAsked = {
            context.getSharedPreferences(LEGACY_REVIEW_PREFS, Context.MODE_PRIVATE)
                .getBoolean(LEGACY_REVIEW_ASKED_KEY, false)
        }
    )

    private val migrationDone = AtomicBoolean(false)

    private object Keys {
        val ASKED = booleanPreferencesKey("review_asked")
        val FIRST_EXPORT_COMPLETED = booleanPreferencesKey("first_export_completed")
        val ENTRY_DAYS = stringSetPreferencesKey("distinct_entry_days")
    }

    override val isEligibleForReview: Flow<Boolean> = dataStore.data
        .onStart { migrateLegacyAskedIfNeeded() }
        .map { prefs ->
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

    override suspend fun isEligibleNow(): Boolean {
        migrateLegacyAskedIfNeeded()
        return InAppReviewPolicy.isEligible(dataStore.data.first().toState())
    }

    /**
     * Migra el flag antiguo de `SharedPreferences("finai_review")/asked` al DataStore nuevo una sola vez,
     * para que una instalación que ya recibió la reseña desde el chat no la reciba otra vez.
     */
    private suspend fun migrateLegacyAskedIfNeeded() {
        if (migrationDone.get()) return
        val alreadyAsked = dataStore.data.first()[Keys.ASKED] == true
        if (!alreadyAsked && legacyReviewAsked()) {
            dataStore.edit { prefs ->
                prefs[Keys.ASKED] = true
            }
        }
        migrationDone.set(true)
    }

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
