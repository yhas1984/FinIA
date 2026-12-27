package com.gastos.feature.chatbot

import com.gastos.domain.model.Invoice
import com.gastos.domain.model.Product
import com.gastos.domain.model.TransactionCategories

/** A complete, read-only spending question with an explicit period. */
internal data class SpendingQuestion(val period: String, val subject: String?) {
    fun resolve(invoices: List<Invoice>): ResolvedFinancialQuery {
        if (subject == null) return ResolvedFinancialQuery("gastos", null, null)
        fun matches(value: String?): Boolean =
            value != null && FinancialQueryResolver.normalizeProductName(value) == subject
        val provider: String? = invoices.firstOrNull { matches(it.proveedor) }?.proveedor
        if (provider != null) return ResolvedFinancialQuery("gastos", null, null, provider = provider)
        val category: String? = invoices.firstOrNull { matches(it.categoria) }?.categoria
            ?: TransactionCategories.defaultExpenseCategories.firstOrNull(::matches)
        if (category != null) return ResolvedFinancialQuery("gastos", null, null, category = category)
        val subcategory: String? = invoices.firstOrNull { matches(it.subcategoria) }?.subcategoria
        if (subcategory != null) return ResolvedFinancialQuery("gastos", null, null, subcategory = subcategory)
        // Never drop a missing item and accidentally report all expenses for the month.
        return ResolvedFinancialQuery("productos", subject, "exact")
    }

    /** Match receipt labels, preserving the actual line amounts even for weighted items. */
    fun matchLines(products: List<Product>): ProductMatchResult {
        val item: String = requireNotNull(subject)
        val key: String = ReceiptUnits.productKey(item)
        val lines: List<Product> = products.filter { ReceiptUnits.productKey(it.descripcion) == key }
        if (lines.isEmpty()) return FinancialQueryResolver.matchProducts(products, item, "exact")
        val variants: List<String> = lines.map { it.descripcion.trim() }.distinct()
        return ProductMatchResult(lines, variants, requiresClarification = false, usedGroupMode = variants.size > 1)
    }

    companion object {
        private val spanish: Regex = Regex(
            """(?:(?:me puedes decir|puedes decirme|dime|muestrame|ensename|calcula|suma|ver) )?""" +
                """(?:cuanto (?:dinero )?(?:me )?(?:he gastado|gaste|gasto|llevo gastado|llevo gastando)(?: en total)?|""" +
                """(?:(?:cual es|cual fue|cuales son|a cuanto ascienden?) )?(?:el )?(?:total de |resumen de )?""" +
                """(?:(?:mi|mis|los|el) )?gastos?(?: total(?:es)?)?) """ +
                """(?:en (.+?) )?(?:de |del |en )?""" +
                """(hoy|esta semana|este mes|este ano|mes actual|(?:el )?mes pasado|(?:el )?mes anterior|lo que va de mes)""" +
                """(?: en (.+))?"""
        )
        private val english: Regex = Regex(
            """(?:how much (?:did i spend|have i spent)|(?:show me )?(?:my )?(?:total )?(?:expenses|spending))""" +
                """(?: on (.+?))? (?:for )?(today|this week|this month|this year|last month)(?: on (.+))?"""
        )
        private val qualifiers: Regex = Regex(
            """\b(?:en|con|sin|menos|excepto|frente|comparado|desde|hasta|por|y|o|on|at|and|or|without|excluding|vs)\b"""
        )

        fun parse(text: String): SpendingQuestion? {
            val question: String = FinancialQueryResolver.normalizeProductName(text)
                .removePrefix("por favor ").removeSuffix(" por favor").removeSuffix(" please")
            val match: MatchResult = spanish.matchEntire(question) ?: english.matchEntire(question) ?: return null
            val (before: String, period: String, after: String) = match.destructured
            if (before.isNotEmpty() && after.isNotEmpty()) return null
            val subject: String? = (before + after).ifEmpty { null }
            if (subject != null && qualifiers.containsMatchIn(subject)) return null
            return SpendingQuestion(FinancialQueryResolver.normalizePeriod(period), subject)
        }
    }
}
