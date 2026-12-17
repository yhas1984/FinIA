package com.gastos.widget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WidgetPromoSessionViewModelTest {

    @Test
    fun `new process session starts without capture signal nor visible promo`() {
        val session = WidgetPromoSessionViewModel()
        assertFalse(session.captureSavedInSession)
        assertFalse(session.visibleInVisit)
        assertFalse(session.fallbackInVisit)
    }

    @Test
    fun `capture saved enables context signal for the session`() {
        val session = WidgetPromoSessionViewModel()
        session.onCaptureSaved()
        assertTrue(session.captureSavedInSession)
        assertFalse(session.visibleInVisit)
    }

    @Test
    fun `offer stays visible during visit and clears on leaving home`() {
        val session = WidgetPromoSessionViewModel()
        session.onCaptureSaved()
        session.showOffer()
        assertTrue(session.visibleInVisit)
        assertFalse(session.displayedInVisit)
        assertFalse(session.fallbackInVisit)

        session.onDisplayed()
        assertTrue(session.displayedInVisit)

        session.clearVisit()
        assertFalse(session.visibleInVisit)
        assertFalse(session.displayedInVisit)
        assertFalse(session.fallbackInVisit)
        // La señal de sesión sigue viva, pero el aviso ya mostrado no se vuelve a ofrecer.
        assertTrue(session.captureSavedInSession)

        // Al volver a Inicio en la misma sesión no hay visita activa que mostrar.
        assertFalse(session.visibleInVisit)
    }

    @Test
    fun `unsupported launcher shows fallback directly and failed pin switches offer to fallback`() {
        val fallback = WidgetPromoSessionViewModel()
        fallback.onCaptureSaved()
        fallback.showFallback()
        assertTrue(fallback.visibleInVisit)
        assertTrue(fallback.fallbackInVisit)

        val failedPin = WidgetPromoSessionViewModel()
        failedPin.onCaptureSaved()
        failedPin.showOffer()
        failedPin.switchToFallback()
        assertTrue(failedPin.visibleInVisit)
        assertTrue(failedPin.fallbackInVisit)
    }

    @Test
    fun `session state lives in activity viewmodel and not in saved instance state`() {
        val source = File("src/main/java/com/gastos/MainActivity.kt").readText()
        assertTrue(source.contains("val widgetPromoSession: WidgetPromoSessionViewModel = hiltViewModel()"))
        assertTrue(source.contains("widgetPromoSession.onCaptureSaved()"))
        assertTrue(source.contains("widgetPromoSession.onDisplayed()"))
        assertTrue(source.contains("onWidgetPromoShown()"))
        assertTrue(source.contains("widgetPromoSession.displayedInVisit"))
        assertFalse(source.contains("rememberSaveable { mutableStateOf(false) }\n    var widgetPromo"))
        assertFalse(source.contains("var captureSavedInSession by rememberSaveable"))
        assertFalse(source.contains("var widgetPromoVisibleInVisit by rememberSaveable"))
        assertFalse(source.contains("var widgetPromoFallbackInVisit by rememberSaveable"))
    }
}
