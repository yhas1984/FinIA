package com.gastos.feature.backup

import com.gastos.domain.review.InAppReviewTracker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupReviewTest {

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

    private fun preview(invoices: Int = 0, incomes: Int = 0, products: Int = 0) = BackupPreview(
        createdAt = 0L,
        appVersionName = "1.9.17",
        databaseVersion = 21,
        invoiceCount = invoices,
        productCount = products,
        incomeCount = incomes,
        imageCount = 0
    )

    @Test
    fun `empty local backup does not count as value moment`() = runTest {
        val tracker = FakeTracker()

        recordLocalBackupForReview(tracker, preview())

        assertEquals(0, tracker.exports)
    }

    @Test
    fun `local backup with one expense counts as value moment`() = runTest {
        val tracker = FakeTracker()

        recordLocalBackupForReview(tracker, preview(invoices = 1))

        assertEquals(1, tracker.exports)
    }

    @Test
    fun `local backup with one income counts as value moment`() = runTest {
        val tracker = FakeTracker()

        recordLocalBackupForReview(tracker, preview(incomes = 1))

        assertEquals(1, tracker.exports)
    }
}
