package com.gastos.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BillingCatalogTest {

    @Test
    fun `catalog keeps the one-time premium and adds the ai subscription`() {
        val premium = BillingCatalog.all.single { it.productId == "finai_premium" }
        val subscription = BillingCatalog.all.single { it.productId == "finai_ai_150" }

        assertEquals(BillingProductKind.INAPP, premium.kind)
        assertTrue(premium.basePlanIds.isEmpty())
        assertEquals(BillingProductKind.SUBS, subscription.kind)
        assertEquals(listOf("mensual", "anual"), subscription.basePlanIds)
        assertEquals(1, BillingCatalog.ofKind(BillingProductKind.INAPP).size)
        assertEquals(1, BillingCatalog.ofKind(BillingProductKind.SUBS).size)
    }

    @Test
    fun `product queries split INAPP and SUBS without losing any SKU`() {
        val groups = BillingCatalog.productQueryGroups()

        assertEquals(listOf("finai_premium"), groups[BillingProductKind.INAPP])
        assertEquals(listOf("finai_ai_150"), groups[BillingProductKind.SUBS])
        assertEquals(
            BillingCatalog.all.map { it.productId }.toSet(),
            groups.values.flatten().toSet()
        )
        groups.forEach { (kind, ids) ->
            assertTrue(ids.all { id -> BillingCatalog.all.single { it.productId == id }.kind == kind })
        }
    }

    @Test
    fun `subscription accepts only the two contract base plans`() {
        assertTrue(BillingCatalog.isValidBasePlan("mensual"))
        assertTrue(BillingCatalog.isValidBasePlan("anual"))
        assertFalse(BillingCatalog.isValidBasePlan(null))
        assertFalse(BillingCatalog.isValidBasePlan("semanal"))
    }

    @Test
    fun `launch offer is only a play-provided label and never a hardcoded price`() {
        assertEquals("7,99 €/mes", BillingCatalog.fallbackPrice("mensual"))
        assertEquals("79,99 €/año", BillingCatalog.fallbackPrice("anual"))
        val offer = AiPlanOffer(
            basePlanId = "mensual",
            offerToken = "token",
            priceSummary = "5,99 €/mes",
            formattedPrice = "5,99 €",
            offerId = "lanzamiento",
            isLaunchOffer = true,
            pricingPhases = listOf(AiPricePhase("5,99 €", "P1M", 1))
        )
        assertEquals("5,99 €/mes", offer.priceSummary)
        assertTrue(offer.isLaunchOffer)
        assertFalse(BillingCatalog.isValidBasePlan("lanzamiento"))
    }

    @Test
    fun `two price phases show promo duration and later renewal`() {
        val phases = listOf(
            AiPricePhase("5,99 €", "P1M", 12),
            AiPricePhase("7,99 €", "P1M", 1)
        )
        assertEquals(
            "5,99 €/mes durante 12 meses, luego 7,99 €/mes",
            buildPriceSummary(phases)
        )
    }

    @Test
    fun `annual single phase uses year suffix`() {
        assertEquals("79,99 €/año", buildPriceSummary(listOf(AiPricePhase("79,99 €", "P1Y", 1))))
    }
}
