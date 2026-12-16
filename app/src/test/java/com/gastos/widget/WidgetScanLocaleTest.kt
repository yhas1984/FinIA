package com.gastos.widget

import com.gastos.isIsolatedWidgetProcess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class WidgetScanLocaleTest {

    private val en = Locale.forLanguageTag("en-US")
    private val es = Locale.forLanguageTag("es-ES")

    // Simula la resolución de recursos values/ y values-en/ por locale, sin Android framework.
    private fun localizedLabels(locale: Locale): List<String> = when (locale.language) {
        "en" -> listOf("Scan", "Attach")
        else -> listOf("Escanear", "Adjuntar")
    }

    private val widths = mapOf(
        "Escanear" to 4.3987f,
        "Adjuntar" to 4.1509f,
        "Scan" to 2.3901f,
        "Attach" to 3.1960f
    )

    private fun baseSp(
        size: WidgetSize,
        widthDp: Float,
        heightDp: Float,
        fontScale: Float,
        locale: Locale
    ): Int = WidgetScanTextSize.commonTextSizeSp(
        size = size,
        widthDp = widthDp,
        heightDp = heightDp,
        fontScale = fontScale,
        labels = localizedLabels(locale),
        widthDpPerSp = { label -> widths.getValue(label) }
    )

    @Test
    fun `resolves host locale from system locale list with default fallback`() {
        assertEquals(en, resolveWidgetLocale(listOf(en), es))
        assertEquals(es, resolveWidgetLocale(listOf(es, en), en))
        assertEquals(en, resolveWidgetLocale(emptyList(), en))
        assertEquals(es, resolveWidgetLocale(listOf(Locale.forLanguageTag("")), es))
    }

    @Test
    fun `english host locale uses Scan and Attach metrics`() {
        val locale = resolveWidgetLocale(listOf(en), es)
        assertEquals(listOf("Scan", "Attach"), localizedLabels(locale))
        // 2×1 110×56 al 100 % → base 14 (14 sp) en ambos botones.
        assertEquals(14, baseSp(WidgetSize.X2_1, 110f, 56f, 1f, locale))
        // 2×1 160×56 al 200 % → base 9 (18 sp efectivos).
        val s2x1 = WidgetScanTextSize.commonTextSizes(
            WidgetSize.X2_1, 160f, 56f, 2f, localizedLabels(locale), { widths.getValue(it) }
        )
        assertEquals(9, s2x1.baseSp)
        assertEquals(18f, s2x1.cameraSp * 2f, 0.01f)
        assertEquals(18f, s2x1.documentSp * 2f, 0.01f)
        // 4×1 250×56 al 200 % → base 12 (24 sp efectivos).
        val s4x1 = WidgetScanTextSize.commonTextSizes(
            WidgetSize.X4_1, 250f, 56f, 2f, localizedLabels(locale), { widths.getValue(it) }
        )
        assertEquals(12, s4x1.baseSp)
        assertEquals(24f, s4x1.cameraSp * 2f, 0.01f)
        assertEquals(24f, s4x1.documentSp * 2f, 0.01f)
    }

    @Test
    fun `spanish host locale keeps Escanear and Adjuntar metrics`() {
        val locale = resolveWidgetLocale(listOf(es), en)
        assertEquals(listOf("Escanear", "Adjuntar"), localizedLabels(locale))
        assertEquals(10, baseSp(WidgetSize.X2_1, 110f, 56f, 1f, locale))
        assertEquals(8, baseSp(WidgetSize.X2_1, 160f, 56f, 2f, locale))
        assertEquals(8, baseSp(WidgetSize.X4_1, 250f, 56f, 2f, locale))
    }

    @Test
    fun `isolated process guard matches onCreate on API 26 and 27`() {
        // API <28: un UID que no es de aplicación (proceso aislado) debe cortar el refresco.
        assertTrue(
            isIsolatedWidgetProcess(
                sdkInt = 26,
                isIsolatedApi28 = { error("No debe llamarse a Process.isIsolated en API 26") },
                myUid = 99000,
                isApplicationUid = { false }
            )
        )
        assertTrue(
            isIsolatedWidgetProcess(
                sdkInt = 27,
                isIsolatedApi28 = { error("No debe llamarse a Process.isIsolated en API 27") },
                myUid = 99000,
                isApplicationUid = { false }
            )
        )
        // API <28 con UID normal de la app: no es aislado, debe refrescar.
        assertFalse(
            isIsolatedWidgetProcess(
                sdkInt = 27,
                isIsolatedApi28 = { error("No debe llamarse a Process.isIsolated en API 27") },
                myUid = 10000,
                isApplicationUid = { true }
            )
        )
        // API >=28 usa Process.isIsolated().
        assertTrue(
            isIsolatedWidgetProcess(
                sdkInt = 28,
                isIsolatedApi28 = { true },
                myUid = 10000,
                isApplicationUid = { true }
            )
        )
        assertFalse(
            isIsolatedWidgetProcess(
                sdkInt = 33,
                isIsolatedApi28 = { false },
                myUid = 10000,
                isApplicationUid = { true }
            )
        )
    }
}
