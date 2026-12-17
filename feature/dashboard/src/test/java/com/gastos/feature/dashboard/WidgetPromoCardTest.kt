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
    fun `compact horizontal layout applies on short screens up to 130 percent`() {
        assertTrue(shouldUseCompactHorizontalLayout(screenHeightDp = 411, fontScale = 1f))
        assertTrue(shouldUseCompactHorizontalLayout(screenHeightDp = 411, fontScale = 1.3f))
        assertFalse(shouldUseCompactHorizontalLayout(screenHeightDp = 411, fontScale = 1.5f))
        assertFalse(shouldUseCompactHorizontalLayout(screenHeightDp = 842, fontScale = 1f))
        assertFalse(shouldUseCompactHorizontalLayout(screenHeightDp = 842, fontScale = 2f))
    }

    @Test
    fun `promo copy matches final Spanish and English wording`() {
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
        assertTrue(es.contains("Añade Escanear documento a tu pantalla de\\u00A0inicio y escanea con la cámara o adjunta una imagen o PDF sin buscar la app."))
        assertTrue(es.contains("Añadir a inicio"))
        assertTrue(es.contains("Ahora no"))
        assertTrue(es.contains("Añádelo a tu pantalla de\\u00A0inicio"))
        assertTrue(es.contains("Mantén pulsado un espacio libre en tu pantalla de\\u00A0inicio, entra en Widgets, busca FinAI y elige Escanear documento."))
        assertTrue(es.contains("Entendido"))

        assertTrue(en.contains("Do you scan invoices often?"))
        assertTrue(en.contains("Add Scan document to your home screen and scan with the camera or attach an image or PDF without searching for the app."))
        assertTrue(en.contains("Add to home screen"))
        assertTrue(en.contains("Not now"))
        assertTrue(en.contains("Add Scan document to your home screen"))
        assertTrue(en.contains("Touch and hold an empty space on your home screen, open Widgets, find FinAI, then choose Scan document."))
        assertTrue(en.contains("Got it"))
    }

    @Test
    fun `card has no extra close affordance and uses A Tinta tonal surface`() {
        val source = File("src/main/java/com/gastos/feature/dashboard/WidgetPromoCard.kt").readText()
        assertFalse(source.contains("Icons.Default.Close"))
        assertFalse(source.contains("IconButton("))
        assertTrue(source.contains("RoundedCornerShape(24.dp)"))
        assertTrue(source.contains("MaterialTheme.colorScheme.surfaceVariant"))
        assertTrue(source.contains("heightIn(min = 48.dp)"))
        assertTrue(source.contains("Icons.Default.PhotoCamera"))
        assertTrue(source.contains("widget_promo_fallback_dismiss"))
        assertTrue(source.contains("CompactHorizontalPromoContent("))
        assertTrue(source.contains("titleMedium.copy(lineBreak = LineBreak.Heading)"))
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
