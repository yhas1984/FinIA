package com.gastos.data.review

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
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

/** Nombres usados por versiones anteriores (SharedPreferences `finai_review`). */
private const val LEGACY_REVIEW_PREFS = "finai_review"
private const val LEGACY_REVIEW_ASKED_KEY = "asked"

@Singleton
class DataStoreInAppReviewTracker internal constructor(
    private val dataStore: DataStore<Preferences>,
    /** `true` si una versión anterior ya pidió la reseña desde el chat (SharedPreferences "finai_review"). */
    private val legacyReviewAsked: () -> Boolean = { false },
    /** Inyectable para tests deterministas de la espera de 60 días. */
    private val nowProvider: () -> Long = System::currentTimeMillis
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
        val LAST_ASKED_AT_MS = longPreferencesKey("last_review_asked_at_ms")
        val FIRST_EXPORT_COMPLETED = booleanPreferencesKey("first_export_completed")
        val SAVED_ENTRIES_COUNT = intPreferencesKey("saved_entries_count")
        val ENTRY_DAYS = stringSetPreferencesKey("distinct_entry_days")
        val CYCLE_ENTRY_DAYS = stringSetPreferencesKey("cycle_distinct_entry_days")
        val CYCLE_EXPORT_COMPLETED = booleanPreferencesKey("cycle_export_completed")
        val CYCLE_SAVED_ENTRIES_COUNT = intPreferencesKey("cycle_saved_entries_count")
    }

    override val isEligibleForReview: Flow<Boolean> = dataStore.data
        .onStart {
            migrateLegacyAskedIfNeeded()
            healClockRollbackIfNeeded()
        }
        .map { prefs ->
            InAppReviewPolicy.isEligible(prefs.toState(nowProvider()))
        }

    override suspend fun recordExportCompleted() {
        dataStore.edit { prefs ->
            prefs[Keys.FIRST_EXPORT_COMPLETED] = true
            prefs[Keys.CYCLE_EXPORT_COMPLETED] = true
        }
    }

    override suspend fun recordEntryCreated(epochDay: Long) {
        dataStore.edit { prefs ->
            val dayToken = epochDay.toString()

            val currentFirst = prefs[Keys.ENTRY_DAYS] ?: emptySet()
            if (dayToken !in currentFirst &&
                currentFirst.size < InAppReviewPolicy.MIN_DISTINCT_ENTRY_DAYS
            ) {
                prefs[Keys.ENTRY_DAYS] = currentFirst + dayToken
            }

            val currentCycle = prefs[Keys.CYCLE_ENTRY_DAYS] ?: emptySet()
            if (dayToken !in currentCycle &&
                currentCycle.size < InAppReviewPolicy.MIN_REPEAT_DISTINCT_ENTRY_DAYS
            ) {
                prefs[Keys.CYCLE_ENTRY_DAYS] = currentCycle + dayToken
            }

            val firstSaved = (prefs[Keys.SAVED_ENTRIES_COUNT] ?: 0)
                .coerceAtMost(InAppReviewPolicy.MIN_SAVED_ENTRIES)
            if (firstSaved < InAppReviewPolicy.MIN_SAVED_ENTRIES) {
                prefs[Keys.SAVED_ENTRIES_COUNT] = firstSaved + 1
            }

            val cycleSaved = (prefs[Keys.CYCLE_SAVED_ENTRIES_COUNT] ?: 0)
                .coerceAtMost(InAppReviewPolicy.MIN_SAVED_ENTRIES)
            if (cycleSaved < InAppReviewPolicy.MIN_SAVED_ENTRIES) {
                prefs[Keys.CYCLE_SAVED_ENTRIES_COUNT] = cycleSaved + 1
            }
        }
    }

    override suspend fun isEligibleNow(): Boolean {
        migrateLegacyAskedIfNeeded()
        healClockRollbackIfNeeded()
        return InAppReviewPolicy.isEligible(dataStore.data.first().toState(nowProvider()))
    }

    /**
     * Instalaciones que ya recibieron la reseña antes de existir el timestamp (flag nuevo o legacy
     * de SharedPreferences) arrancan su espera de 60 días **ahora**, sin contar la actividad previa
     * como «nueva»: así una actualización no dispara la reseña de golpe.
     *
     * Decisión de producto confirmada: se prefiere este comportamiento conservador a estimar una
     * fecha de reseña que no se puede demostrar. Quien ya había cumplido el ciclo espera 60 días
     * desde la actualización, no recibe una petición sorpresa.
     */
    private suspend fun migrateLegacyAskedIfNeeded() {
        if (migrationDone.get()) return

        val snapshot = dataStore.data.first()
        if (snapshot[Keys.LAST_ASKED_AT_MS] == null &&
            (snapshot[Keys.ASKED] == true || legacyReviewAsked())
        ) {
            dataStore.edit { prefs ->
                // Segunda comprobación dentro de la transacción por si otro proceso escribió antes.
                if (prefs[Keys.LAST_ASKED_AT_MS] == null) {
                    prefs[Keys.LAST_ASKED_AT_MS] = nowProvider()
                    prefs[Keys.ASKED] = true
                    prefs[Keys.CYCLE_EXPORT_COMPLETED] = false
                    prefs[Keys.CYCLE_ENTRY_DAYS] = emptySet()
                    prefs[Keys.CYCLE_SAVED_ENTRIES_COUNT] = 0
                }
            }
        }
        migrationDone.set(true)
    }

    /**
     * Si el reloj del móvil se corrigió hacia atrás, `last_review_asked_at_ms` puede quedar en el
     * futuro y aplazar la reseña años. Se reescribe a `now` para que la espera segura de 60 días
     * arranque desde el reloj corregido; nunca dispara de inmediato.
     */
    private suspend fun healClockRollbackIfNeeded() {
        val nowMs = nowProvider()
        val lastAskedAt = dataStore.data.first()[Keys.LAST_ASKED_AT_MS] ?: return
        if (lastAskedAt <= nowMs) return
        dataStore.edit { prefs ->
            val current = prefs[Keys.LAST_ASKED_AT_MS] ?: return@edit
            if (current > nowMs) prefs[Keys.LAST_ASKED_AT_MS] = nowMs
        }
    }

    override suspend fun markReviewAsked() {
        val nowMs = nowProvider()
        dataStore.edit { prefs ->
            prefs[Keys.ASKED] = true
            prefs[Keys.LAST_ASKED_AT_MS] = nowMs
            prefs[Keys.CYCLE_EXPORT_COMPLETED] = false
            prefs[Keys.CYCLE_ENTRY_DAYS] = emptySet()
            prefs[Keys.CYCLE_SAVED_ENTRIES_COUNT] = 0
        }
    }

    private fun Preferences.toState(nowMs: Long): ReviewEligibilityState = ReviewEligibilityState(
        hasCompletedFirstExport = this[Keys.FIRST_EXPORT_COMPLETED] ?: false,
        distinctEntryDaysCount = (this[Keys.ENTRY_DAYS] ?: emptySet()).size,
        savedEntriesCount = this[Keys.SAVED_ENTRIES_COUNT] ?: 0,
        lastReviewAskedAtMs = this[Keys.LAST_ASKED_AT_MS],
        nowMs = nowMs,
        hasCompletedCycleExport = this[Keys.CYCLE_EXPORT_COMPLETED] ?: false,
        cycleDistinctEntryDaysCount = (this[Keys.CYCLE_ENTRY_DAYS] ?: emptySet()).size,
        cycleSavedEntriesCount = this[Keys.CYCLE_SAVED_ENTRIES_COUNT] ?: 0
    )
}
