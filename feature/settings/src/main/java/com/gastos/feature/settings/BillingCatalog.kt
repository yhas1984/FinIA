package com.gastos.feature.settings

/** Catálogo Play Billing: pago único Pro (BYOK) y suscripción IA con dos planes base. */
enum class BillingProductKind { INAPP, SUBS }

data class BillingProductSpec(
    val productId: String,
    val kind: BillingProductKind,
    val basePlanIds: List<String> = emptyList()
)

object BillingCatalog {

    const val PREMIUM_PRODUCT_ID = "finai_premium"
    const val AI_SUBSCRIPTION_PRODUCT_ID = "finai_ai_150"
    const val AI_BASE_PLAN_MONTHLY = "mensual"
    const val AI_BASE_PLAN_ANNUAL = "anual"

    val premium = BillingProductSpec(PREMIUM_PRODUCT_ID, BillingProductKind.INAPP)
    val aiSubscription = BillingProductSpec(
        AI_SUBSCRIPTION_PRODUCT_ID,
        BillingProductKind.SUBS,
        listOf(AI_BASE_PLAN_MONTHLY, AI_BASE_PLAN_ANNUAL)
    )

    val all: List<BillingProductSpec> = listOf(premium, aiSubscription)

    fun ofKind(kind: BillingProductKind): List<BillingProductSpec> = all.filter { it.kind == kind }

    /** Play Billing exige una petición por tipo; nunca mezclar INAPP y SUBS. */
    fun productQueryGroups(): Map<BillingProductKind, List<String>> =
        all.groupBy({ it.kind }, { it.productId })

    fun isValidBasePlan(basePlanId: String?): Boolean =
        basePlanId != null && basePlanId in aiSubscription.basePlanIds

    /** Precio de referencia del contrato; Play siempre manda el precio formateado real. */
    fun fallbackPrice(basePlanId: String): String? = when (basePlanId) {
        AI_BASE_PLAN_MONTHLY -> "7,99 €/mes"
        AI_BASE_PLAN_ANNUAL -> "79,99 €/año"
        else -> null
    }
}

/** Fase de precio de Play; se conserva para mostrar promo y renovación posterior. */
data class AiPricePhase(
    val formattedPrice: String,
    val billingPeriod: String? = null,
    val billingCycleCount: Int = 1
)

/** Oferta base ya consultada en Play, lista para `launchBillingFlow` con `offerToken`. */
data class AiPlanOffer(
    val basePlanId: String,
    val offerToken: String,
    val priceSummary: String?,
    val formattedPrice: String? = priceSummary,
    val offerId: String? = null,
    val isLaunchOffer: Boolean = false,
    val pricingPhases: List<AiPricePhase> = emptyList()
)

internal fun buildPriceSummary(phases: List<AiPricePhase>): String? {
    if (phases.isEmpty()) return null
    if (phases.size == 1) return phaseLabel(phases.first())
    val first = phases.first()
    val renewal = phases.last()
    return "${phaseLabel(first)} durante ${phaseDuration(first)}, luego ${phaseLabel(renewal)}"
}

private fun phaseLabel(phase: AiPricePhase): String =
    phase.formattedPrice + when (phase.billingPeriod?.uppercase()) {
        "P1M" -> "/mes"
        "P1Y" -> "/año"
        "P1W" -> "/semana"
        "P1D" -> "/día"
        else -> ""
    }

private fun phaseDuration(phase: AiPricePhase): String {
    val cycles = phase.billingCycleCount.coerceAtLeast(1)
    val singular = when (phase.billingPeriod?.uppercase()) {
        "P1M" -> "mes"
        "P1Y" -> "año"
        "P1W" -> "semana"
        "P1D" -> "día"
        else -> "periodo"
    }
    val plural = when (singular) {
        "mes" -> "meses"
        "año" -> "años"
        "semana" -> "semanas"
        "día" -> "días"
        else -> "periodos"
    }
    return if (cycles > 1) "$cycles $plural" else "1 $singular"
}
