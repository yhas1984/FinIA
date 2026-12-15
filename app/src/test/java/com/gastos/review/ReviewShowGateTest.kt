package com.gastos.review

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewShowGateTest {

    private fun canShow(
        route: String? = "dashboard",
        isResumed: Boolean = true,
        isLoading: Boolean = false,
        onboardingSeen: Boolean = true,
        profileSelected: Boolean = true,
        overlayVisible: Boolean = false
    ) = ReviewShowGate.canShow(
        route = route,
        isResumed = isResumed,
        isLoading = isLoading,
        onboardingSeen = onboardingSeen,
        profileSelected = profileSelected,
        overlayVisible = overlayVisible
    )

    @Test
    fun `safe landing routes with settled state allow review`() {
        val routes = listOf(
            "dashboard",
            "invoices",
            "incomes",
            "movements",
            "statistics",
            "quarter_detail",
            "settings",
            "settings/{section}",
            "backup",
            "backup/{section}"
        )
        routes.forEach { route ->
            assertTrue("debería permitir $route", canShow(route = route))
        }
    }

    @Test
    fun `edit, welcome, premium, chat and modal routes block review`() {
        val routes = listOf(
            "welcome",
            "edit_invoice/{invoiceId}?date={date}",
            "edit_income/{incomeId}?date={date}",
            "premium",
            "premium?focus={focus}",
            "chatbot",
            "automation",
            "automation/wallet",
            "personalize",
            "movement/{source}/{uuid}",
            "calendar",
            null
        )
        routes.forEach { route ->
            assertFalse("no debería permitir $route", canShow(route = route))
        }
    }

    @Test
    fun `overlay, loading, onboarding or incomplete profile block review`() {
        assertFalse(canShow(overlayVisible = true))
        assertFalse(canShow(isLoading = true))
        assertFalse(canShow(onboardingSeen = false))
        assertFalse(canShow(profileSelected = false))
    }

    @Test
    fun `not resumed blocks review`() {
        assertFalse(canShow(isResumed = false))
    }
}
