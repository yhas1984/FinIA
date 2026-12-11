package com.gastos.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Resultado de comprobar el entitlement antes de una tarea Premium en segundo plano. */
enum class PremiumVerification {
    /** Confirmado activo (Play, pago único o sesión IA fresca). */
    ACTIVE,
    /** Google Play respondió y no hay compra que conceda Pro. */
    INACTIVE,
    /** No se pudo confirmar con Play dentro del tiempo acotado. */
    UNVERIFIED
}

/**
 * Estado de la suscripción Premium, expuesto a través de `core:domain`
 * para que módulos que NO pueden depender de `:feature:settings`
 * (p. ej. `:feature:backup`) puedan limitar funciones de pago sin
 * acoplarse al módulo de ajustes.
 *
 * La implementación real es `BillingManager` (en `:feature:settings`),
 * que persiste el estado en SharedPreferences y lo sincroniza con
 * Google Play Billing.
 */
interface PremiumStatusProvider {
    /** Estado reactivo de Premium. `.value` da la lectura síncrona actual. */
    val isPremium: StateFlow<Boolean>

    /**
     * Hay una compra de Pro guardada en este móvil, aunque Play todavía no la haya
     * confirmado en esta sesión. Mientras sea true no se debe ofrecer comprar otra vez.
     */
    val hasStoredLifetimePro: StateFlow<Boolean>
        get() = MutableStateFlow(false)

    /**
     * Play ya respondió si hay o no una compra en esta sesión. Mientras sea false la UI
     * debe mostrar «Comprobando», nunca «Pro activo» ni «Comprar».
     */
    val isPurchaseStateKnown: StateFlow<Boolean>
        get() = MutableStateFlow(true)

    /** Fuerza una nueva consulta/restauración de la compra guardada. */
    fun restorePremiumPurchase() {}

    /**
     * Espera, como máximo [timeoutMs], a una verificación fresca de Play cuando el estado
     * local no concede Pro. La implementación por defecto no bloquea: los dobles de test y
     * proveedores sin Billing usan el valor actual.
     */
    suspend fun verifyFreshPremium(timeoutMs: Long = DEFAULT_VERIFY_TIMEOUT_MS): PremiumVerification =
        if (isPremium.value) PremiumVerification.ACTIVE else PremiumVerification.INACTIVE

    companion object {
        const val DEFAULT_VERIFY_TIMEOUT_MS = 7_000L
    }
}
