package com.gastos.widget

import com.gastos.domain.widget.WidgetPromoState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetPromoPolicyTest {

    private fun ready(
        onboardingSeen: Boolean = true,
        profileSelected: Boolean = true,
        isLoading: Boolean = false,
        onDashboard: Boolean = true,
        isResumed: Boolean = true,
        captureSavedInSession: Boolean = true,
        promoState: WidgetPromoState? = WidgetPromoState(scanCompleted = true, resolved = false),
        widgetFlowActive: Boolean = false
    ) = widgetPromoContextReady(
        onboardingSeen = onboardingSeen,
        profileSelected = profileSelected,
        isLoading = isLoading,
        onDashboard = onDashboard,
        isResumed = isResumed,
        captureSavedInSession = captureSavedInSession,
        promoState = promoState,
        widgetFlowActive = widgetFlowActive
    )

    @Test
    fun `offer appears on home after saving a scan in this session`() {
        assertTrue(ready())
        assertTrue(shouldShowWidgetPromo(contextReady = ready(), widgetAlreadyPinned = false))
    }

    @Test
    fun `cold start never offers even with a persisted unresolved scan signal`() {
        assertFalse(ready(captureSavedInSession = false))
        assertFalse(
            shouldShowWidgetPromo(
                contextReady = ready(captureSavedInSession = false),
                widgetAlreadyPinned = false
            )
        )
        // Aún no se ha podido comprobar si el widget está colocado: no se muestra todavía.
        assertFalse(shouldShowWidgetPromo(contextReady = ready(), widgetAlreadyPinned = null))
    }

    @Test
    fun `never offers during onboarding, without profile, while loading or off home`() {
        assertFalse(ready(onboardingSeen = false))
        assertFalse(ready(profileSelected = false))
        assertFalse(ready(isLoading = true))
        assertFalse(ready(onDashboard = false))
        assertFalse(ready(isResumed = false))
    }

    @Test
    fun `resolved promo or capture without context signal never offers`() {
        assertFalse(ready(promoState = WidgetPromoState(scanCompleted = true, resolved = true)))
        assertFalse(ready(promoState = WidgetPromoState(scanCompleted = false, resolved = false)))
        assertFalse(ready(promoState = null))
    }

    @Test
    fun `already pinned widget hides the card and widget scan flow takes precedence`() {
        assertFalse(shouldShowWidgetPromo(contextReady = ready(), widgetAlreadyPinned = true))
        assertFalse(ready(widgetFlowActive = true))
        assertFalse(ready(widgetFlowActive = true, promoState = WidgetPromoState(true, false)))
    }

    @Test
    fun `pin fallback only shows when requested on a resumed home with onboarding done`() {
        fun fallback(
            onboardingSeen: Boolean = true,
            profileSelected: Boolean = true,
            isLoading: Boolean = false,
            onDashboard: Boolean = true,
            isResumed: Boolean = true,
            fallbackRequested: Boolean = true,
            widgetFlowActive: Boolean = false
        ) = shouldShowWidgetPinFallback(
            onboardingSeen = onboardingSeen,
            profileSelected = profileSelected,
            isLoading = isLoading,
            onDashboard = onDashboard,
            isResumed = isResumed,
            fallbackRequested = fallbackRequested,
            widgetFlowActive = widgetFlowActive
        )

        assertTrue(fallback())
        assertFalse(fallback(fallbackRequested = false))
        assertFalse(fallback(onboardingSeen = false))
        assertFalse(fallback(profileSelected = false))
        assertFalse(fallback(isLoading = true))
        assertFalse(fallback(onDashboard = false))
        assertFalse(fallback(isResumed = false))
        assertFalse(fallback(widgetFlowActive = true))
    }

    @Test
    fun `pin outcomes map launcher support and request result`() {
        assertEquals(WidgetPinOutcome.UNSUPPORTED, widgetPinOutcome(supported = false, requested = false))
        assertEquals(WidgetPinOutcome.UNSUPPORTED, widgetPinOutcome(supported = false, requested = true))
        assertEquals(WidgetPinOutcome.REQUESTED, widgetPinOutcome(supported = true, requested = true))
        assertEquals(WidgetPinOutcome.FAILED, widgetPinOutcome(supported = true, requested = false))
    }
}
