package com.gastos.data.review

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.gastos.domain.review.InAppReviewPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataStoreInAppReviewTrackerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val day = InAppReviewPolicy.MILLIS_PER_DAY
    private val baseNow = 1_700_000_000_000L

    private fun CoroutineScope.store(name: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            scope = this,
            produceFile = { File(tmp.newFolder(), "$name.preferences_pb") }
        )

    @Test
    fun `multiple entries on same day count once and 5th distinct day unlocks review`() = runTest {
        val tracker = DataStoreInAppReviewTracker(store("same_day"), nowProvider = { baseNow })

        repeat(6) { tracker.recordEntryCreated(epochDay = 20_000L) }
        assertFalse(tracker.isEligibleNow())

        tracker.recordEntryCreated(20_001L)
        tracker.recordEntryCreated(20_002L)
        tracker.recordEntryCreated(20_003L)
        assertFalse(tracker.isEligibleNow())

        tracker.recordEntryCreated(20_004L)
        assertTrue(tracker.isEligibleNow())
        assertTrue(tracker.isEligibleForReview.first())
    }

    @Test
    fun `first export unlocks review immediately until marked asked`() = runTest {
        val tracker = DataStoreInAppReviewTracker(store("first_export"), nowProvider = { baseNow })

        assertFalse(tracker.isEligibleNow())
        tracker.recordExportCompleted()
        assertTrue(tracker.isEligibleNow())

        tracker.markReviewAsked()
        assertFalse(tracker.isEligibleNow())
        assertFalse(tracker.isEligibleForReview.first())
    }

    @Test
    fun `repeat needs 60 days and 3 new distinct entry days`() = runTest {
        var now = baseNow
        val tracker = DataStoreInAppReviewTracker(store("repeat_days"), nowProvider = { now })

        repeat(5) { offset -> tracker.recordEntryCreated(epochDay = 21_000L + offset) }
        assertTrue(tracker.isEligibleNow())
        tracker.markReviewAsked()

        // Actividad nueva del ciclo, pero aún dentro de la espera.
        tracker.recordEntryCreated(epochDay = 22_000L)
        tracker.recordEntryCreated(epochDay = 22_001L)
        tracker.recordEntryCreated(epochDay = 22_002L)
        now = baseNow + 59 * day
        assertFalse(tracker.isEligibleNow())

        now = baseNow + 60 * day
        assertTrue(tracker.isEligibleNow())
        assertTrue(tracker.isEligibleForReview.first())
    }

    @Test
    fun `repeat needs new activity and 60 days alone never unlocks`() = runTest {
        var now = baseNow
        val tracker = DataStoreInAppReviewTracker(store("repeat_no_activity"), nowProvider = { now })

        tracker.recordExportCompleted()
        tracker.markReviewAsked()

        now = baseNow + 60 * day
        assertFalse(tracker.isEligibleNow())

        tracker.recordEntryCreated(epochDay = 23_000L)
        tracker.recordEntryCreated(epochDay = 23_001L)
        assertFalse(tracker.isEligibleNow())

        tracker.recordEntryCreated(epochDay = 23_002L)
        assertTrue(tracker.isEligibleNow())
    }

    @Test
    fun `a new real export after 60 days unlocks the repeat`() = runTest {
        var now = baseNow
        val tracker = DataStoreInAppReviewTracker(store("repeat_export"), nowProvider = { now })

        tracker.recordExportCompleted()
        tracker.markReviewAsked()

        now = baseNow + 60 * day
        assertFalse(tracker.isEligibleNow())

        tracker.recordExportCompleted()
        assertTrue(tracker.isEligibleNow())
    }

    @Test
    fun `marking asked resets the cycle counters for the next period`() = runTest {
        var now = baseNow
        val tracker = DataStoreInAppReviewTracker(store("cycle_reset"), nowProvider = { now })

        repeat(5) { offset -> tracker.recordEntryCreated(epochDay = 24_000L + offset) }
        tracker.markReviewAsked()

        tracker.recordEntryCreated(epochDay = 25_000L)
        tracker.recordEntryCreated(epochDay = 25_001L)
        tracker.recordEntryCreated(epochDay = 25_002L)
        tracker.recordExportCompleted()
        now = baseNow + 60 * day
        assertTrue(tracker.isEligibleNow())

        tracker.markReviewAsked()
        now += 60 * day
        assertFalse(tracker.isEligibleNow())

        tracker.recordEntryCreated(epochDay = 26_000L)
        tracker.recordEntryCreated(epochDay = 26_001L)
        tracker.recordEntryCreated(epochDay = 26_002L)
        assertTrue(tracker.isEligibleNow())
    }

    @Test
    fun `legacy SharedPreferences asked migrates without timestamp and waits 60 days`() = runTest {
        var now = baseNow
        val tracker = DataStoreInAppReviewTracker(
            store("legacy_prefs"),
            legacyReviewAsked = { true },
            nowProvider = { now }
        )
        // Actividad antigua que sí cumplía el primer disparo antes de actualizar.
        repeat(5) { offset -> tracker.recordEntryCreated(epochDay = 27_000L + offset) }
        tracker.recordExportCompleted()

        assertFalse(tracker.isEligibleNow())

        now = baseNow + 60 * day
        // La actividad previa a la migración no cuenta como «nueva».
        assertFalse(tracker.isEligibleNow())

        tracker.recordEntryCreated(epochDay = 28_000L)
        tracker.recordEntryCreated(epochDay = 28_001L)
        tracker.recordEntryCreated(epochDay = 28_002L)
        assertTrue(tracker.isEligibleNow())
    }

    @Test
    fun `review_asked flag without timestamp also migrates once`() = runTest {
        var now = baseNow
        val dataStore = store("asked_flag")
        dataStore.edit { prefs ->
            prefs[booleanPreferencesKey("review_asked")] = true
        }
        val tracker = DataStoreInAppReviewTracker(dataStore, nowProvider = { now })

        tracker.recordExportCompleted()
        assertFalse(tracker.isEligibleNow())

        now = baseNow + 60 * day
        assertFalse(tracker.isEligibleNow())

        tracker.recordEntryCreated(epochDay = 29_000L)
        tracker.recordEntryCreated(epochDay = 29_001L)
        tracker.recordEntryCreated(epochDay = 29_002L)
        assertTrue(tracker.isEligibleNow())
    }

    @Test
    fun `clock rollback heals the stored timestamp to now and waits a full period`() = runTest {
        var now = baseNow
        val tracker = DataStoreInAppReviewTracker(store("clock_rollback"), nowProvider = { now })

        repeat(5) { offset -> tracker.recordEntryCreated(epochDay = 30_000L + offset) }
        tracker.markReviewAsked()

        // El reloj se corrige 30 días hacia atrás: no debe quedar bloqueado hasta la fecha futura.
        now = baseNow - 30 * day
        assertFalse(tracker.isEligibleNow())

        tracker.recordEntryCreated(epochDay = 31_000L)
        tracker.recordEntryCreated(epochDay = 31_001L)
        tracker.recordEntryCreated(epochDay = 31_002L)

        now = baseNow - 30 * day + 59 * day
        assertFalse(tracker.isEligibleNow())
        now = baseNow - 30 * day + 60 * day
        assertTrue(tracker.isEligibleNow())
    }

    @Test
    fun `flow recomputes eligibility after 60 days on a fresh collection`() = runTest {
        var now = baseNow
        val tracker = DataStoreInAppReviewTracker(store("flow_recheck"), nowProvider = { now })

        tracker.recordExportCompleted()
        tracker.markReviewAsked()
        tracker.recordEntryCreated(epochDay = 32_000L)
        tracker.recordEntryCreated(epochDay = 32_001L)
        tracker.recordEntryCreated(epochDay = 32_002L)

        assertFalse(tracker.isEligibleForReview.first())

        // Sin tocar DataStore: una nueva recolección usa el reloj actualizado.
        now = baseNow + 60 * day
        assertTrue(tracker.isEligibleForReview.first())
    }

    @Test
    fun `keeps eligibility when legacy flag is not set`() = runTest {
        val tracker = DataStoreInAppReviewTracker(
            store("no_legacy"),
            legacyReviewAsked = { false },
            nowProvider = { baseNow }
        )

        tracker.recordExportCompleted()
        assertTrue(tracker.isEligibleNow())
    }
}
