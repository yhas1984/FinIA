package com.gastos.feature.chatbot

import com.gastos.domain.model.Product
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

/** Interpret only stand-alone unit suffixes. A pack size such as "Rice 1 kg" is part of the name. */
internal object ReceiptUnits {
    private val symbols: Map<String, String> = mapOf(
        "kg" to "kg", "kgs" to "kg", "kilo" to "kg", "kilos" to "kg", "kilogramo" to "kg", "kilogramos" to "kg",
        "g" to "g", "gr" to "g", "gramos" to "g", "l" to "l", "litros" to "l", "ml" to "ml",
        "ud" to COUNT, "uds" to COUNT, "unidad" to COUNT, "unidades" to COUNT, "unit" to COUNT, "units" to COUNT
    )
    private val plural: Regex = Regex("""(?<=[aeiou])s$""")

    fun symbol(name: String): String? {
        val label: String = FinancialQueryResolver.normalizeProductName(name)
        val stem: String = label.substringBeforeLast(' ', "")
        if (stem.isBlank() || stem.last().isDigit()) return null
        return symbols[label.substringAfterLast(' ')]
    }

    fun productKey(name: String): String {
        val label: String = FinancialQueryResolver.normalizeProductName(name)
        val stem: String = if (symbol(name) == null) label else label.substringBeforeLast(' ')
        return stem.replace(plural, "")
    }
}

/** Empty symbol means sold by the piece. Null means the receipt doesn't establish a unit. */
private const val COUNT = ""
internal class ProductQuantities(
    products: List<Product>,
    locale: Locale,
    private val count: (String, Boolean) -> String,
    private val unknown: (String) -> String
) {
    private val numbers: NumberFormat = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 6 }
    private val explicit: Map<String, Set<String>> = products
        .mapNotNull { item -> ReceiptUnits.symbol(item.descripcion)?.let { ReceiptUnits.productKey(item.descripcion) to it } }
        .groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }

    private fun unit(item: Product): String? {
        ReceiptUnits.symbol(item.descripcion)?.let { return it }
        if (item.cantidad % 1.0 == 0.0) return COUNT
        // A fractional line may share a unit with the same product on another receipt in this report.
        return explicit[ReceiptUnits.productKey(item.descripcion)]?.singleOrNull()?.takeUnless { it == COUNT }
    }

    fun format(items: List<Product>): String = items.groupBy(::unit).entries.joinToString(" + ") { (unit, lines) ->
        val total: BigDecimal = lines.sumOf { it.cantidad.toBigDecimal() }
        val value: String = numbers.format(total)
        when (unit) {
            COUNT -> count(value, total.compareTo(BigDecimal.ONE) == 0)
            null -> unknown(value)
            else -> "$value $unit"
        }
    }
}
