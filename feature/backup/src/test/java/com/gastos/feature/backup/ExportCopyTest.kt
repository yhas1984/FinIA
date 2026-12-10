package com.gastos.feature.backup

import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** B2: en Fase A no quedan CTA ni referencias de compra en la hoja de exportación. */
class ExportCopyTest {

    @Test
    fun `export sheet never sells CSV or links to Pro purchase`() {
        val source = File("src/main/java/com/gastos/feature/backup/ExportAdvisorSheet.kt").readText()
        listOf("CSV en Pro", "Ver Pro", "Comprar", "pago único").forEach { phrase ->
            assertFalse("ExportAdvisorSheet contiene «$phrase»", source.contains(phrase, ignoreCase = true))
        }
    }

    @Test
    fun `locked CSV copy says coming soon without price`() {
        listOf(
            "src/main/res/values/strings.xml",
            "src/main/res/values-en/strings.xml"
        ).forEach { path ->
            val xml = File(path).readText()
            assertFalse("$path no debe vender Pro", xml.contains("CSV es una función Pro", ignoreCase = true))
            assertFalse("$path no debe vender Pro", xml.contains("CSV is a Pro feature", ignoreCase = true))
        }
    }
}
