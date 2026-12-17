package com.gastos.feature.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WidgetPromoCardTest {

    @Test
    fun `promo actions stack from 1_5x for accessibility text`() {
        assertFalse(widgetPromoActionsStacked(1f))
        assertFalse(widgetPromoActionsStacked(1.5f))
        assertTrue(widgetPromoActionsStacked(1.6f))
        assertTrue(widgetPromoActionsStacked(2f))
    }

    @Test
    fun `promo copy exists in Spanish and English resources`() {
        val keys = listOf(
            "widget_promo_title",
            "widget_promo_body",
            "widget_promo_add",
            "widget_promo_dismiss",
            "widget_promo_fallback_title",
            "widget_promo_fallback_body",
            "widget_promo_fallback_dismiss"
        )
        val es = File("src/main/res/values/strings.xml").readText()
        val en = File("src/main/res/values-en/strings.xml").readText()
        keys.forEach { key ->
            assertTrue("falta $key en values", es.contains("name=\"$key\""))
            assertTrue("falta $key en values-en", en.contains("name=\"$key\""))
        }
        assertTrue(es.contains("¿Escaneas facturas a menudo?"))
        assertTrue(es.contains("Añade Escanear documento a tu pantalla de inicio"))
        assertTrue(es.contains("Añadir a inicio"))
        assertTrue(es.contains("Ahora no"))
        assertTrue(en.contains("Do you scan invoices often?"))
        assertTrue(en.contains("Add Scan document to your home screen"))
        assertTrue(en.contains("Add to home screen"))
        assertTrue(en.contains("Not now"))
    }

    @Test
    fun `dashboard shows promo only on regular home and not in customization`() {
        val source = File("src/main/java/com/gastos/feature/dashboard/DashboardScreen.kt").readText()
        val condition = "if (!customizationOnly && widgetPromo != WidgetPromoUiState.HIDDEN)"
        assertTrue(source.contains(condition))
        val promoBlock = source.substringAfter(condition, missingDelimiterValue = "")
            .substringBefore("val excluded", missingDelimiterValue = "")
        assertTrue(promoBlock.contains("WidgetPromoCard("))
        assertTrue(promoBlock.contains("onWidgetPromoAdd"))
        assertTrue(promoBlock.contains("onWidgetPromoDismiss"))
        assertTrue(promoBlock.contains("onWidgetPinFallbackDismiss"))
    }
}
