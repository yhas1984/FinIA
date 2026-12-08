package com.gastos.repository

import com.gastos.domain.account.SubscriptionPurchase
import kotlinx.coroutines.flow.StateFlow

/** Compras que Play entrega al cliente y que hay que vincular a la cuenta en `/v2`. */
interface AccountPurchaseProvider {

    /** Token de la compra única `finai_premium`, si está activa. */
    val premiumPurchaseToken: StateFlow<String?>

    /** Compra de `finai_ai_150` pendiente de verificar/vincular. */
    val aiSubscriptionPurchase: StateFlow<SubscriptionPurchase?>
}
