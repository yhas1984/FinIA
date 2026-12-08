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

    fun isValidBasePlan(basePlanId: String?): Boolean =
        basePlanId != null && basePlanId in aiSubscription.basePlanIds

    /** Precio de referencia del contrato; Play siempre manda el precio formateado real. */
    fun fallbackPrice(basePlanId: String): String? = when (basePlanId) {
        AI_BASE_PLAN_MONTHLY -> "7,99 €/mes"
        AI_BASE_PLAN_ANNUAL -> "79,99 €/año"
        else -> null
    }
}

/** Oferta base ya consultada en Play, lista para `launchBillingFlow` con `offerToken`. */
data class AiPlanOffer(
    val basePlanId: String,
    val offerToken: String,
    val formattedPrice: String?,
    val offerId: String? = null,
    val isLaunchOffer: Boolean = false
)
