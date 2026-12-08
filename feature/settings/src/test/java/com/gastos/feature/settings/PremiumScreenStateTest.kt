package com.gastos.feature.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumScreenStateTest {

    @Test
    fun `active play subscription without link only offers linking`() {
        val state = aiIncludedPurchaseState(
            monthlyPrice = "5,99 €",
            annualPrice = "79,99 €",
            isPlayActive = true,
            isLinked = false
        )

        assertTrue(state.showLink)
        assertFalse(state.showPurchaseButtons)
        assertFalse(state.monthlyEnabled)
        assertFalse(state.annualEnabled)
    }

    @Test
    fun `linked subscription hides linking and blocks a second purchase`() {
        val state = aiIncludedPurchaseState(
            monthlyPrice = "5,99 €",
            annualPrice = "79,99 €",
            isPlayActive = true,
            isLinked = true
        )

        assertFalse(state.showLink)
        assertTrue(state.showPurchaseButtons)
        assertFalse(state.monthlyEnabled)
        assertFalse(state.annualEnabled)
    }

    @Test
    fun `without a play subscription both plans stay available`() {
        val state = aiIncludedPurchaseState(
            monthlyPrice = "5,99 €",
            annualPrice = "79,99 €",
            isPlayActive = false,
            isLinked = false
        )

        assertFalse(state.showLink)
        assertTrue(state.showPurchaseButtons)
        assertTrue(state.monthlyEnabled)
        assertTrue(state.annualEnabled)
    }

    @Test
    fun `missing prices keep the plan disabled while play loads`() {
        val state = aiIncludedPurchaseState(
            monthlyPrice = null,
            annualPrice = null,
            isPlayActive = false,
            isLinked = false
        )

        assertFalse(state.monthlyEnabled)
        assertFalse(state.annualEnabled)
    }
}
