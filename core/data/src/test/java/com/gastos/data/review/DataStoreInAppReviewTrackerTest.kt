package com.gastos.data.review

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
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

    @Test
    fun `multiple entries on same day count once and 5th distinct day unlocks review`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tmp.newFolder(), "review_days.preferences_pb") }
        )
        val tracker = DataStoreInAppReviewTracker(dataStore)

        repeat(6) { tracker.recordEntryCreated(epochDay = 20_000L) }
        assertFalse(tracker.isEligibleNow())

        tracker.recordEntryCreated(epochDay = 20_001L)
        tracker.recordEntryCreated(epochDay = 20_002L)
        tracker.recordEntryCreated(epochDay = 20_003L)
        assertFalse(tracker.isEligibleNow())

        tracker.recordEntryCreated(epochDay = 20_004L)
        assertTrue(tracker.isEligibleNow())
        assertTrue(tracker.isEligibleForReview.first())

        tracker.markReviewAsked()
        assertFalse(tracker.isEligibleNow())
    }

    @Test
    fun `first export unlocks review immediately until marked asked`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tmp.newFolder(), "review_export.preferences_pb") }
        )
        val tracker = DataStoreInAppReviewTracker(dataStore)

        assertFalse(tracker.isEligibleNow())
        tracker.recordExportCompleted()
        assertTrue(tracker.isEligibleNow())

        tracker.markReviewAsked()
        assertFalse(tracker.isEligibleNow())
    }

    @Test
    fun `migrates legacy SharedPreferences asked flag on first eligibility check`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tmp.newFolder(), "review_legacy.preferences_pb") }
        )
        val tracker = DataStoreInAppReviewTracker(dataStore, legacyReviewAsked = { true })

        tracker.recordExportCompleted()
        assertFalse(tracker.isEligibleNow())
        assertFalse(tracker.isEligibleForReview.first())

        // El DataStore nuevo ya tiene el flag: una nueva instancia sin el proveedor antiguo sigue bloqueada.
        val recreated = DataStoreInAppReviewTracker(dataStore)
        assertFalse(recreated.isEligibleNow())
    }

    @Test
    fun `keeps eligibility when legacy flag is not set`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tmp.newFolder(), "review_no_legacy.preferences_pb") }
        )
        val tracker = DataStoreInAppReviewTracker(dataStore, legacyReviewAsked = { false })

        tracker.recordExportCompleted()
        assertTrue(tracker.isEligibleNow())
    }
}
