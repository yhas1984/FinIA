package com.gastos.domain.review

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppReviewPolicyTest {

    @Test
    fun `not eligible before export and before 5 distinct entry days`() {
        for (days in 0..4) {
            assertFalse(
                InAppReviewPolicy.isEligible(
                    ReviewEligibilityState(
                        alreadyAsked = false,
                        hasCompletedFirstExport = false,
                        distinctEntryDaysCount = days
                    )
                )
            )
        }
    }

    @Test
    fun `eligible after first CSV or PDF export even with zero entries`() {
        assertTrue(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    alreadyAsked = false,
                    hasCompletedFirstExport = true,
                    distinctEntryDaysCount = 0
                )
            )
        )
    }

    @Test
    fun `eligible on 5th entry across distinct days without export`() {
        assertTrue(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    alreadyAsked = false,
                    hasCompletedFirstExport = false,
                    distinctEntryDaysCount = 5
                )
            )
        )
    }

    @Test
    fun `never eligible once already asked`() {
        assertFalse(
            InAppReviewPolicy.isEligible(
                ReviewEligibilityState(
                    alreadyAsked = true,
                    hasCompletedFirstExport = true,
                    distinctEntryDaysCount = 10
                )
            )
        )
    }
}
