package com.gastos.domain.review

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppReviewPolicyTest {

    private val day = InAppReviewPolicy.MILLIS_PER_DAY
    private val askedAt = 1_700_000_000_000L

    @Test
    fun `not eligible before export and before 5 distinct entry days`() {
        for (days in 0..4) {
            assertFalse(
                InAppReviewPolicy.isEligible(
                    ReviewEligibilityState(
                        hasCompletedFirstExport = false,
                        distinctEntryDaysCount = days,
                        nowMs = askedAt
                    )
                )
            )
        }
    }

    @Test
    fun `eligible after first export even with zero entries`() {
        assertTrue(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    hasCompletedFirstExport = true,
                    distinctEntryDaysCount = 0,
                    nowMs = askedAt
                )
            )
        )
    }

    @Test
    fun `eligible after 3 saved entries even on same day without export`() {
        assertFalse(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    savedEntriesCount = 2,
                    distinctEntryDaysCount = 1,
                    nowMs = askedAt
                )
            )
        )
        assertTrue(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    savedEntriesCount = 3,
                    distinctEntryDaysCount = 1,
                    nowMs = askedAt
                )
            )
        )
    }

    @Test
    fun `never eligible before 60 days even with 3 new saved entries`() {
        assertFalse(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    lastReviewAskedAtMs = askedAt,
                    nowMs = askedAt + 59 * day,
                    cycleSavedEntriesCount = 3
                )
            )
        )
    }

    @Test
    fun `eligible at 60 days with 3 new saved entries in the cycle`() {
        assertTrue(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    lastReviewAskedAtMs = askedAt,
                    nowMs = askedAt + 60 * day,
                    cycleSavedEntriesCount = 3
                )
            )
        )
    }

    @Test
    fun `legacy saved entries counter cannot retrigger after a request`() {
        assertFalse(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    savedEntriesCount = 10,
                    lastReviewAskedAtMs = askedAt,
                    nowMs = askedAt + 60 * day,
                    cycleSavedEntriesCount = 0
                )
            )
        )
    }

    @Test
    fun `eligible on 5th entry across distinct days without export`() {
        assertTrue(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    hasCompletedFirstExport = false,
                    distinctEntryDaysCount = 5,
                    nowMs = askedAt
                )
            )
        )
    }

    @Test
    fun `never eligible before 60 days even with new activity`() {
        assertFalse(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    lastReviewAskedAtMs = askedAt,
                    nowMs = askedAt + 59 * day,
                    hasCompletedCycleExport = true,
                    cycleDistinctEntryDaysCount = 10
                )
            )
        )
    }

    @Test
    fun `not eligible at 60 days without new activity`() {
        assertFalse(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    lastReviewAskedAtMs = askedAt,
                    nowMs = askedAt + 60 * day,
                    hasCompletedCycleExport = false,
                    cycleDistinctEntryDaysCount = 0
                )
            )
        )
    }

    @Test
    fun `not eligible at 60 days with only 2 new entry days`() {
        assertFalse(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    lastReviewAskedAtMs = askedAt,
                    nowMs = askedAt + 60 * day,
                    cycleDistinctEntryDaysCount = 2
                )
            )
        )
    }

    @Test
    fun `eligible at exactly 60 days with 3 new entry days`() {
        assertTrue(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    lastReviewAskedAtMs = askedAt,
                    nowMs = askedAt + 60 * day,
                    cycleDistinctEntryDaysCount = 3
                )
            )
        )
    }

    @Test
    fun `eligible at 60 days with a new real export`() {
        assertTrue(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    lastReviewAskedAtMs = askedAt,
                    nowMs = askedAt + 60 * day,
                    hasCompletedCycleExport = true,
                    cycleDistinctEntryDaysCount = 0
                )
            )
        )
    }

    @Test
    fun `clock rollback never triggers immediately`() {
        assertFalse(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    lastReviewAskedAtMs = askedAt + day,
                    nowMs = askedAt,
                    hasCompletedCycleExport = true,
                    cycleDistinctEntryDaysCount = 10
                )
            )
        )
    }

    @Test
    fun `legacy first-cycle counters cannot retrigger after a request`() {
        assertFalse(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    hasCompletedFirstExport = true,
                    distinctEntryDaysCount = 20,
                    lastReviewAskedAtMs = askedAt,
                    nowMs = askedAt + 60 * day,
                    hasCompletedCycleExport = false,
                    cycleDistinctEntryDaysCount = 0
                )
            )
        )
    }
}
