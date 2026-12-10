package com.gastos.domain.account

/** Usuario de Firebase Auth, sin datos financieros. */
data class AccountUser(
    val uid: String,
    val email: String?,
    val displayName: String?,
    val providers: List<String>
)

sealed interface AccountAuthState {
    /** Firebase no está configurado en este build (falta google-services.json). */
    data object Unavailable : AccountAuthState
    data object SignedOut : AccountAuthState
    data class SignedIn(val user: AccountUser) : AccountAuthState
}

sealed interface AccountAuthResult {
    data class Success(val user: AccountUser) : AccountAuthResult
    data class Failure(val code: String?, val message: String) : AccountAuthResult
    /** Operación sin usuario resultante (p. ej. recuperación de contraseña). */
    data object RequestAccepted : AccountAuthResult
}

/** Tipo de perfil que se sincroniza con `PUT /v2/account/profile`. */
enum class AccountProfileType(val wireValue: String) {
    PARTICULAR("particular"),
    AUTONOMO("autonomo");

    companion object {
        /** Devuelve null si el usuario aún no eligió perfil: nunca inventar Autónomo. */
        fun fromSettingsMode(mode: String?): AccountProfileType? = when (mode?.uppercase()) {
            "PARTICULAR" -> PARTICULAR
            "AUTONOMO" -> AUTONOMO
            else -> null
        }
    }
}

/** Cabeceras X-FinAI-* de cuota. */
data class QuotaSnapshot(
    val periodo: String? = null,
    val escaneosRestantes: Int? = null,
    val consultasRestantes: Int? = null,
    val aviso80: Boolean = false,
    val fechaReinicio: String? = null
)

data class SubscriptionInfo(
    val productId: String,
    val basePlanId: String?,
    val estado: String,
    val autoRenovacion: Boolean? = null,
    val finPeriodoPlay: String? = null
)

/** Estado local de la sesión IA (`session_token` + cuota + modo gestionado). */
data class AccountSessionState(
    val sessionToken: String? = null,
    val sessionExpiresAtMillis: Long? = null,
    val subscription: SubscriptionInfo? = null,
    val quota: QuotaSnapshot = QuotaSnapshot(),
    val managedAiEnabled: Boolean = false,
    /** Token/compra presente pero hay que volver a vincular (no es cuota agotada). */
    val needsRelink: Boolean = false,
    /** Este móvil perdió su slot de los 3; la suscripción sigue existiendo en la cuenta. */
    val deviceUnlinked: Boolean = false,
    val warning: String? = null,
    /**
     * Momento de la última verificación del estado con `/v2` (o del vínculo verificado).
     * El entitlement local caduca a los 7 días sin una confirmación reciente.
     */
    val lastStatusAtMs: Long? = null
) {
    val hasActiveSubscription: Boolean
        get() = sessionToken != null && subscription?.estado in setOf("ACTIVA", "EN_GRACIA", "CANCELADA_CON_ACCESO")
}

/** Estado de UI del vínculo entre la compra de Play y la sesión de IA. */
data class SubscriptionLinkState(
    val linking: Boolean = false,
    val linked: Boolean = false,
    val error: String? = null
)

/** Compra de suscripción que Play entrega al cliente y hay que verificar en `/v2`. */
data class SubscriptionPurchase(
    val purchaseToken: String,
    val productId: String,
    val basePlanId: String?
)
