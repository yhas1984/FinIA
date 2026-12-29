package com.gastos.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WidgetScanTextSizeTest {

    // Medidas Manrope SemiBold (dp/sp) de la spec: Escanear/Adjuntar y EN Scan/Attach.
    private val widths = mapOf(
        "Escanear" to 4.3987f,
        "Adjuntar" to 4.1509f,
        "Scan" to 2.3901f,
        "Attach" to 3.1960f
    )
    private val es = listOf("Escanear", "Adjuntar")
    private val en = listOf("Scan", "Attach")
    private val widthOf: (String) -> Float = { widths.getValue(it) }

    private fun sizes(size: WidgetSize, width: Float, height: Float, scale: Float, labels: List<String>) =
        WidgetScanTextSize.commonTextSizes(size, width, height, scale, labels, widthOf)

    private fun assertCase(
        size: WidgetSize,
        width: Float,
        height: Float,
        scale: Float,
        labels: List<String>,
        expectedBase: Int,
        expectedEffective: Float
    ) {
        val result = sizes(size, width, height, scale, labels)
        assertEquals("base ($size $width×$height @$scale)", expectedBase, result.baseSp)
        assertEquals(expectedEffective, result.cameraSp * scale, 0.01f)
        assertEquals(expectedEffective, result.documentSp * scale, 0.01f)
        assertEquals(result.cameraSp, result.documentSp)
    }

    @Test
    fun `2x1 Spanish spec cases keep both buttons at the common size`() {
        assertCase(WidgetSize.X2_1, 160f, 56f, 1f, es, 14, 14f)
        assertCase(WidgetSize.X2_1, 140f, 56f, 1f, es, 14, 14f)
        assertCase(WidgetSize.X2_1, 130f, 56f, 1f, es, 13, 13f)
        assertCase(WidgetSize.X2_1, 110f, 56f, 1f, es, 10, 10f)
        assertCase(WidgetSize.X2_1, 110f, 56f, 1.3f, es, 8, 10.4f)
        assertCase(WidgetSize.X2_1, 110f, 56f, 1.5f, es, 7, 10.5f)
        assertCase(WidgetSize.X2_1, 110f, 56f, 2f, es, 5, 10f)
        assertCase(WidgetSize.X2_1, 160f, 56f, 1.5f, es, 10, 15f)
        assertCase(WidgetSize.X2_1, 160f, 56f, 2f, es, 8, 16f)
        assertCase(WidgetSize.X2_1, 170f, 64f, 2f, es, 8, 16f)
    }

    @Test
    fun `2x1 English spec cases keep both buttons at the common size`() {
        assertCase(WidgetSize.X2_1, 160f, 56f, 1f, en, 14, 14f)
        assertCase(WidgetSize.X2_1, 110f, 56f, 1f, en, 14, 14f)
        assertCase(WidgetSize.X2_1, 110f, 56f, 1.3f, en, 11, 14.3f)
        assertCase(WidgetSize.X2_1, 110f, 56f, 1.5f, en, 9, 13.5f)
        assertCase(WidgetSize.X2_1, 110f, 56f, 2f, en, 7, 14f)
        assertCase(WidgetSize.X2_1, 160f, 56f, 1.5f, en, 12, 18f)
        assertCase(WidgetSize.X2_1, 160f, 56f, 2f, en, 9, 18f)
    }

    @Test
    fun `4x1 Spanish and English spec cases keep both buttons at the common size`() {
        assertCase(WidgetSize.X4_1, 360f, 56f, 1f, es, 14, 14f)
        assertCase(WidgetSize.X4_1, 250f, 56f, 1f, es, 14, 14f)
        assertCase(WidgetSize.X4_1, 250f, 56f, 1.5f, es, 11, 16.5f)
        assertCase(WidgetSize.X4_1, 250f, 56f, 2f, es, 8, 16f)
        assertCase(WidgetSize.X4_1, 360f, 56f, 2f, es, 14, 28f)
        assertCase(WidgetSize.X4_1, 300f, 56f, 1.3f, es, 14, 18.2f)
        assertCase(WidgetSize.X4_1, 250f, 56f, 1.5f, en, 14, 21f)
        assertCase(WidgetSize.X4_1, 250f, 56f, 2f, en, 12, 24f)
        assertCase(WidgetSize.X4_1, 360f, 56f, 2f, en, 14, 28f)
    }

    @Test
    fun `compact mode respects actual height and zero uses the fallback`() {
        for (height in listOf(0f, 40f, 44f, 48f, 56f)) {
            val es2x1 = sizes(WidgetSize.X2_1, 160f, height, 1f, es)
            assertEquals("2×1 ES altura $height", 14, es2x1.baseSp)
            assertEquals(14f, es2x1.cameraSp)
            val es4x1 = sizes(WidgetSize.X4_1, 250f, height, 2f, es)
            assertEquals("4×1 ES altura $height", 8, es4x1.baseSp)
            assertEquals(16f, es4x1.cameraSp * 2f)
            val en4x1 = sizes(WidgetSize.X4_1, 250f, height, 2f, en)
            val expected = when (height) {
                40f -> 8
                44f -> 9
                48f -> 11
                else -> 12
            }
            assertEquals("4×1 EN altura $height", expected, en4x1.baseSp)
            assertEquals(expected.toFloat(), en4x1.cameraSp)
            assertEquals(es4x1.cameraSp, es4x1.documentSp)
            assertEquals(en4x1.cameraSp, en4x1.documentSp)
        }
    }

    @Test
    fun `the wider label of each language sets the shared body`() {
        // En español «Escanear» (4.3987) es más ancho que «Adjuntar» (4.1509);
        // en inglés «Attach» (3.1960) es más ancho que «Scan» (2.3901).
        assertEquals(10, sizes(WidgetSize.X2_1, 110f, 56f, 1f, es).baseSp)
        assertEquals(14, sizes(WidgetSize.X2_1, 110f, 56f, 1f, en).baseSp)
        assertEquals(11, sizes(WidgetSize.X2_1, 110f, 56f, 1f, listOf("Adjuntar", "Adjuntar")).baseSp)
        assertEquals(10, sizes(WidgetSize.X2_1, 110f, 56f, 1f, listOf("Escanear", "Escanear")).baseSp)
        assertEquals(14, sizes(WidgetSize.X2_1, 110f, 56f, 1f, listOf("Attach", "Attach")).baseSp)
        assertEquals(14, sizes(WidgetSize.X2_1, 110f, 56f, 1f, listOf("Scan", "Scan")).baseSp)
    }

    @Test
    fun `both labels always receive the same size and fit with margin across the spec matrix`() {
        val matrix = listOf(
            WidgetSize.X2_1 to listOf(110f, 120f, 130f, 140f, 150f, 160f, 170f),
            WidgetSize.X4_1 to listOf(250f, 280f, 300f, 328f, 340f, 360f)
        )
        val scales = listOf(1f, 1.3f, 1.5f, 2f)
        val heights = listOf(40f, 44f, 48f, 56f, 64f)
        for ((size, widthsDp) in matrix) {
            for (widthDp in widthsDp) {
                for (heightDp in heights) {
                    for (scale in scales) {
                        for (labels in listOf(es, en)) {
                            val result = sizes(size, widthDp, heightDp, scale, labels)
                            assertEquals(
                                "Escanear/Adjuntar deben compartir cuerpo ($size $widthDp×$heightDp @$scale)",
                                result.cameraSp,
                                result.documentSp
                            )
                            assertTrue(result.baseSp in WidgetScanTextSize.MIN_BASE_SP..WidgetScanTextSize.MAX_BASE_SP)
                            val btnH = heightDp - 8f
                            val btnW = (widthDp - 14f) / 2f
                            val (availW, availH) = when (size) {
                                WidgetSize.X2_1 -> btnW to minOf(btnH - (if (heightDp < 56f) 2f else 22f), 26f)
                                WidgetSize.X4_1 -> (btnW - 40f) to minOf(btnH - 8f, 40f)
                            }
                            val effective = result.cameraSp * scale
                            assertTrue("Altura de línea excede el límite", effective * 20f / 14f <= availH + 0.01f)
                            val widest = labels.maxOf { widthOf(it) * effective }
                            assertTrue(
                                "Ancho excede el botón con margen 0,5 dp ($size $widthDp×$heightDp @$scale $labels)",
                                widest <= availW - 0.5f + 0.01f
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `110dp 2x1 at 200 percent keeps Escanear inside the 48dp button without lateral padding`() {
        val result = sizes(WidgetSize.X2_1, 110f, 56f, 2f, es)
        assertEquals(5, result.baseSp)
        assertEquals(10f, result.cameraSp * 2f, 0.001f)
        val escanearDp = widthOf("Escanear") * 10f
        assertTrue("Escanear ocupa $escanearDp dp y el botón mide 48 dp", escanearDp <= 48f - 0.5f)
    }

    @Test
    fun `fallback width and height depend on widget size`() {
        assertEquals(160f, WidgetScanTextSize.widthDp(0, WidgetSize.X2_1))
        assertEquals(360f, WidgetScanTextSize.widthDp(0, WidgetSize.X4_1))
        assertEquals(160f, WidgetScanTextSize.widthDp(160, WidgetSize.X2_1))
        assertEquals(328f, WidgetScanTextSize.widthDp(328, WidgetSize.X4_1))
        assertEquals(56f, WidgetScanTextSize.heightDp(0))
        assertEquals(64f, WidgetScanTextSize.heightDp(64))
    }

    @Test
    fun `layouts avoid autoSize and 2x1 has no lateral padding`() {
        val files = listOf("widget_escaner_rapido.xml", "widget_escaner_rapido_4x1.xml").associateWith { name ->
            listOf(
                File("src/main/res/layout/$name"),
                File("app/src/main/res/layout/$name")
            ).firstOrNull { it.isFile }
        }
        for ((name, file) in files) {
            assertTrue("No se encontró el layout $name", file != null)
            val xml = file!!.readText()
            assertFalse("$name no debe tener autoSize*", xml.contains("autoSize"))
            assertTrue("$name debe tener widget_label_camera", xml.contains("@+id/widget_label_camera"))
            assertTrue("$name debe tener widget_label_document", xml.contains("@+id/widget_label_document"))
            assertTrue("$name debe tener acción cámara", xml.contains("@+id/widget_action_camera"))
            assertTrue("$name debe tener acción documento", xml.contains("@+id/widget_action_document"))
            assertTrue("$name debe mostrar Escanear", xml.contains("@string/widget_escaner_camara"))
            assertTrue("$name debe mostrar Adjuntar", xml.contains("@string/widget_escaner_archivo"))
            assertTrue(
                "$name debe usar la descripción de Adjuntar",
                xml.contains("@string/widget_escaner_cd_imagen_pdf")
            )
        }
        val xml2x1 = files.getValue("widget_escaner_rapido.xml")!!.readText()
        assertFalse("2×1 no debe tener paddingStart lateral", xml2x1.contains("paddingStart"))
        assertFalse("2×1 no debe tener paddingEnd lateral", xml2x1.contains("paddingEnd"))
        val xml4x1 = files.getValue("widget_escaner_rapido_4x1.xml")!!.readText()
        assertTrue("4×1 mantiene padding lateral 6dp", xml4x1.contains("android:paddingStart=\"6dp\""))
        assertTrue("4×1 mantiene padding lateral 6dp", xml4x1.contains("android:paddingEnd=\"6dp\""))
    }
}
