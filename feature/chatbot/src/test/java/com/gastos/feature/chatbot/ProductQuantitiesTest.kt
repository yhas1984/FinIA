package com.gastos.feature.chatbot

import com.gastos.domain.model.Product
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ProductQuantitiesTest {
    private fun line(name: String, amount: Double): Product =
        Product(invoiceId = 1, descripcion = name, cantidad = amount, precioUnitario = 2.0)
    private fun quantities(lines: List<Product>, locale: Locale = Locale.forLanguageTag("es-ES")): ProductQuantities =
        ProductQuantities(lines, locale, { number, single -> if (single) "$number ud" else "$number uds" }, { "$it ?" })

    @Test fun combinesWeightWithOnlyTheSameProduct() {
        val lines: List<Product> = listOf(line("BANANA", 0.58), line("Banana KG", 1.0))
        val formatter: ProductQuantities = quantities(lines)
        assertEquals("1,58 kg", formatter.format(lines))
        assertEquals("0,58 kg", formatter.format(lines.take(1)))
        assertEquals("1 kg", formatter.format(lines.takeLast(1)))
        assertEquals("1.58 kg", quantities(lines, Locale.US).format(lines))
    }

    @Test fun separatesPiecesFromWeightsAndLiquids() {
        val lines: List<Product> = listOf(line("banana uds", 1.0), line("banana kg", 0.625), line("leche L", 1.5))
        assertEquals("1 ud + 0,625 kg + 1,5 l", quantities(lines).format(lines))
    }

    @Test fun unknownFractionDoesNotBorrowWeightFromAnotherItem() {
        val lines: List<Product> = listOf(line("manzanas KG", 0.1), line("pan", 0.5))
        assertEquals("0,1 kg + 0,5 ?", quantities(lines).format(lines))
    }

    @Test fun mixedWeightScalesDoNotImplyUnitsOnAnUnlabelledLine() {
        val lines: List<Product> = listOf(line("nueces", 0.2), line("nueces kg", 0.3), line("nueces g", 100.0))
        assertEquals("0,2 ? + 0,3 kg + 100 g", quantities(lines).format(lines))
    }

    @Test fun aPackSizeIsNotAWeighing() {
        val lines: List<Product> = listOf(line("arroz 5 kg", 2.0), line("harina 500g", 1.0))
        assertEquals("3 uds", quantities(lines).format(lines))
    }

    @Test fun decimalQuantitiesAvoidBinaryResiduesAndIntegerTruncation() {
        val lines: List<Product> = listOf(line("arroz kg", 0.1), line("arroz kilos", 0.2))
        assertEquals("0,3 kg", quantities(lines).format(lines))
    }

    @Test fun priceQueryDistinguishesWholeProductsAndExplicitMeasureLabels() {
        val lines: List<Product> = listOf(line("nueces g", 75.0), line("nueces 100 g", 2.0), line("tarta de nueces", 1.0))
        assertEquals(lines.take(1), SpendingQuestion("mes", "nueces").matchLines(lines).matches)
    }
}
