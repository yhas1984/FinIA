package com.gastos.feature.chatbot

import com.gastos.domain.model.Invoice
import com.gastos.domain.model.InvoiceType
import com.gastos.domain.model.Product
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpendingQuestionTest {
    private val invoice: Invoice = Invoice(fecha = 0L, proveedor = "Tienda QA", tipo = InvoiceType.GASTO,
        total = 90.0, categoria = "Alimentación", subcategoria = "Frutería")
    private fun line(label: String): Product = Product(invoiceId = 1, descripcion = label, precioUnitario = 2.0)

    @Test fun recognizesTheOriginalQuestionWithOrWithoutAccents() {
        for (text: String in listOf("cuanto he gastado este mes?", "¿Cuánto gasté este mes?",
            "CUÁNTO  me he gastado este mes.", "cuánto llevo gastado en lo que va de mes",
            "How much did I spend this month?")) {
            assertEquals(text, SpendingQuestion("mes", null), SpendingQuestion.parse(text))
        }
    }

    @Test fun recognizesShortRequestsAndNaturalVariations() {
        for (text: String in listOf("mi gasto de este mes", "mis gastos de este mes", "GASTOS ESTE MES",
            "¿Cuál es mi gasto total de este mes?", "Dime el total de mis gastos del mes actual",
            "Muéstrame mis gastos de este mes, por favor", "me puedes decir cuánto he gastado en este mes",
            "my spending this month", "Show me my expenses for this month")) {
            assertEquals(text, SpendingQuestion("mes", null), SpendingQuestion.parse(text))
        }
        assertEquals(SpendingQuestion("mes", "banana"), SpendingQuestion.parse("mi gasto de este mes en banana"))
        assertEquals(SpendingQuestion("mes", "banana"), SpendingQuestion.parse("mis gastos en banana de este mes"))
    }

    @Test fun acceptsProductBeforeOrAfterPeriod() {
        for (text: String in listOf("cuanto gaste en banana este mes.", "¿Cuánto he gastado este mes en banana?",
            "How much have I spent on banana this month?")) {
            assertEquals(text, SpendingQuestion("mes", "banana"), SpendingQuestion.parse(text))
        }
        assertEquals(SpendingQuestion("semana", "cafe molido"), SpendingQuestion.parse("cuánto gasté en café molido esta semana"))
        assertEquals(SpendingQuestion("hoy", "pan"), SpendingQuestion.parse("cuánto gasté hoy en pan"))
        assertEquals(SpendingQuestion("año", null), SpendingQuestion.parse("cuánto gasté este año"))
        assertEquals(FinancialQueryResolver.normalizePeriod("mes anterior"),
            SpendingQuestion.parse("cuánto gasté el mes pasado")?.period)
    }

    @Test fun excludesCommandsComparisonsAndAdditionalFilters() {
        for (text: String in listOf("Gasté 20 en banana este mes", "Registra cuánto gasté este mes",
            "cuánto gasté en banana en Lidl este mes", "cuánto gasté en banana este mes en Lidl",
            "cuánto gasté este mes excepto Lidl", "cuánto gasté sin contar Lidl este mes",
            "cuánto gasté en octubre", "cuánto gasté en banana y pan este mes",
            "cuánto gasté al mes de media", "cuánto gasté este mes frente al anterior")) {
            assertNull(text, SpendingQuestion.parse(text))
        }
    }

    @Test fun separatesStoreCategoryAndItemAndNeverDropsAnUnknownSubject() {
        fun resolve(subject: String): ResolvedFinancialQuery = SpendingQuestion("mes", subject).resolve(listOf(invoice))
        assertEquals("Tienda QA", resolve("tienda qa").provider)
        assertEquals("Alimentación", resolve("alimentacion").category)
        assertEquals("Frutería", resolve("fruteria").subcategory)
        assertEquals("productos", resolve("banana").queryType)
        assertEquals("banana", resolve("banana").item)
    }

    @Test fun usesOnlyWholeReceiptLabelsAndTheirPluralOrWeighedForms() {
        val lines: List<Product> = listOf("BANANA", "Bananas", "banana KG", "Yogur de banana", "Bananarama").map(::line)
        for (subject: String in listOf("banana", "bananas")) {
            assertEquals(lines.take(3), SpendingQuestion("mes", subject).matchLines(lines).matches)
        }
    }

    @Test fun avoidsTreatingFlavouredProductsAsAnExactPurchase() {
        val result: ProductMatchResult = SpendingQuestion("mes", "banana").matchLines(listOf(line("Batido de banana")))
        assertTrue(result.matches.isEmpty())
        assertTrue(result.requiresClarification)
        assertTrue(SpendingQuestion("mes", "pan").matchLines(listOf(line("Paneles"))).matches.isEmpty())
    }
}
