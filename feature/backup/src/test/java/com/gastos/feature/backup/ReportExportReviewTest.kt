package com.gastos.feature.backup

import com.gastos.domain.review.InAppReviewTracker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Hallazgo #17 de la auditoría: `previewReport` llamaba a
 * `recordExportCompleted()` igual que una exportación real, así que abrir la
 * vista previa hacía elegible la reseña sin haber exportado nada.
 */
class ReportExportReviewTest {

    private class FakeTracker : InAppReviewTracker {
        var exports = 0
        override val isEligibleForReview: Flow<Boolean> = flowOf(false)
        override suspend fun recordExportCompleted() {
            exports++
        }
        override suspend fun recordEntryCreated(epochDay: Long) = Unit
        override suspend fun isEligibleNow(): Boolean = false
        override suspend fun markReviewAsked() = Unit
    }

    @Test
    fun `preview does not count as a completed export`() = runTest {
        val tracker = FakeTracker()

        recordReportExportForReview(tracker, preview = true)

        assertEquals(0, tracker.exports)
    }

    @Test
    fun `real export still counts as a completed export`() = runTest {
        val tracker = FakeTracker()

        recordReportExportForReview(tracker, preview = false)

        assertEquals(1, tracker.exports)
    }
}
