package com.gastos.widget

import com.gastos.domain.widget.WidgetPromoState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WidgetPromoPolicyTest {

    private fun baseReady(
        onboardingSeen: Boolean = true,
        profileSelected: Boolean = true,
        isLoading: Boolean = false,
        onDashboard: Boolean = true,
        isResumed: Boolean = true,
        widgetFlowActive: Boolean = false,
        snackbarVisible: Boolean = false
    ) = widgetPromoBaseReady(
        onboardingSeen = onboardingSeen,
        profileSelected = profileSelected,
        isLoading = isLoading,
        onDashboard = onDashboard,
        isResumed = isResumed,
        widgetFlowActive = widgetFlowActive,
        snackbarVisible = snackbarVisible
    )

    @Test
    fun `base ready only on a resumed home with profile, onboarding done and no widget flow`() {
        assertTrue(baseReady())
        assertFalse(baseReady(onboardingSeen = false))
        assertFalse(baseReady(profileSelected = false))
        assertFalse(baseReady(isLoading = true))
        assertFalse(baseReady(onDashboard = false))
        assertFalse(baseReady(isResumed = false))
        assertFalse(baseReady(widgetFlowActive = true))
        assertFalse(baseReady(snackbarVisible = true))
    }

    @Test
    fun `eligible only after saving a capture in this session while offer is available`() {
        val offer = WidgetPromoState(scanCompleted = true, shown = false)
        assertTrue(widgetPromoOfferEligible(baseReady = true, captureSavedInSession = true, promoState = offer))

        // Arranque en frío: no hay señal de sesión aunque esté persistido el escaneo.
        assertFalse(widgetPromoOfferEligible(baseReady = true, captureSavedInSession = false, promoState = offer))
        // Ya mostrado, sin señal de escaneo o estado aún cargando.
        assertFalse(widgetPromoOfferEligible(baseReady = true, captureSavedInSession = true, promoState = WidgetPromoState(true, shown = true)))
        assertFalse(widgetPromoOfferEligible(baseReady = true, captureSavedInSession = true, promoState = WidgetPromoState(false, shown = false)))
        assertFalse(widgetPromoOfferEligible(baseReady = true, captureSavedInSession = true, promoState = null))
        assertFalse(widgetPromoOfferEligible(baseReady = false, captureSavedInSession = true, promoState = offer))
    }

    @Test
    fun `decision skips when already pinned without consuming the impression`() {
        assertEquals(
            WidgetPromoDecision.SKIP_PINNED,
            decideWidgetPromoOnHome(
                eligible = true,
                alreadyVisibleInVisit = false,
                widgetAlreadyPinned = true,
                pinSupported = true
            )
        )
        assertEquals(
            WidgetPromoDecision.SKIP_PINNED,
            decideWidgetPromoOnHome(
                eligible = true,
                alreadyVisibleInVisit = false,
                widgetAlreadyPinned = true,
                pinSupported = false
            )
        )
    }

    @Test
    fun `decision shows offer when launcher supports pinning and fallback directly when it does not`() {
        assertEquals(
            WidgetPromoDecision.SHOW_OFFER,
            decideWidgetPromoOnHome(
                eligible = true,
                alreadyVisibleInVisit = false,
                widgetAlreadyPinned = false,
                pinSupported = true
            )
        )
        assertEquals(
            WidgetPromoDecision.SHOW_FALLBACK,
            decideWidgetPromoOnHome(
                eligible = true,
                alreadyVisibleInVisit = false,
                widgetAlreadyPinned = false,
                pinSupported = false
            )
        )
    }

    @Test
    fun `decision is none when not eligible or already shown in this visit`() {
        assertEquals(
            WidgetPromoDecision.NONE,
            decideWidgetPromoOnHome(
                eligible = false,
                alreadyVisibleInVisit = false,
                widgetAlreadyPinned = false,
                pinSupported = true
            )
        )
        assertEquals(
            WidgetPromoDecision.NONE,
            decideWidgetPromoOnHome(
                eligible = true,
                alreadyVisibleInVisit = true,
                widgetAlreadyPinned = false,
                pinSupported = true
            )
        )
    }

    @Test
    fun `card stays visible during the visit even after persisted shown and respects fallback variant`() {
        assertEquals(WidgetPromoCardKind.OFFER, widgetPromoCardKind(baseReady = true, visibleInVisit = true, fallbackInVisit = false))
        assertEquals(WidgetPromoCardKind.PIN_FALLBACK, widgetPromoCardKind(baseReady = true, visibleInVisit = true, fallbackInVisit = true))
        assertEquals(WidgetPromoCardKind.HIDDEN, widgetPromoCardKind(baseReady = true, visibleInVisit = false, fallbackInVisit = true))
        assertEquals(WidgetPromoCardKind.HIDDEN, widgetPromoCardKind(baseReady = false, visibleInVisit = true, fallbackInVisit = false))
    }

    @Test
    fun `pin outcomes map launcher support and request result`() {
        assertEquals(WidgetPinOutcome.UNSUPPORTED, widgetPinOutcome(supported = false, requested = false))
        assertEquals(WidgetPinOutcome.UNSUPPORTED, widgetPinOutcome(supported = false, requested = true))
        assertEquals(WidgetPinOutcome.REQUESTED, widgetPinOutcome(supported = true, requested = true))
        assertEquals(WidgetPinOutcome.FAILED, widgetPinOutcome(supported = true, requested = false))
    }

    @Test
    fun `promo is wired to hide fab and wait for snackbars and only triggers on saved capture`() {
        val main = File("src/main/java/com/gastos/MainActivity.kt").readText()
        // El FAB (y su coachmark) no se compone mientras la tarjeta está activa: sin solape
        // independientemente de que FloatingButtonPosition.edge sea LEFT o RIGHT.
        assertTrue(main.contains("val visibleFloatingButton = floatingButton?.takeIf { !widgetPromoActive && !reformEnabled }"))
        assertTrue(main.contains("val showAssistantFabOnboarding = !reformEnabled && !widgetPromoActive && shouldShowAssistantFabOnboarding("))
        assertTrue(main.contains("val widgetPromoOnScreen = widgetPromoActive && widgetPromoSession.displayedInVisit"))
        assertTrue(main.contains("snackbarVisible = snackbarHostState.currentSnackbarData != null"))
        assertTrue(main.contains("widgetPromoSession.onDisplayed()"))
        assertTrue(main.contains("QuickScanWidgets.isAnyPlaced(context)"))
        val chat = File("../feature/chatbot/src/main/java/com/gastos/feature/chatbot/ChatbotScreen.kt").readText()
        assertTrue(chat.contains("LaunchedEffect(captureState.saved?.uuid)"))
        assertTrue(chat.contains("if (captureState.saved != null) onCaptureSaved()"))
    }
}
