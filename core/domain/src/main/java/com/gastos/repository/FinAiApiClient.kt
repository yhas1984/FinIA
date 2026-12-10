package com.gastos.repository

import com.gastos.domain.account.AccountProfileType
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.domain.account.SubscriptionInfo

data class AccountProfile(
    val uid: String?,
    val email: String?,
    val authProviders: List<String>,
    val profileType: String?,
    val hasProLegacy: Boolean,
    val subscriptionStatus: String?
)

data class VerifySubscriptionRequest(
    val packageName: String,
    val productType: String,
    val productId: String,
    val basePlanId: String? = null,
    val purchaseToken: String,
    val playIntegrityToken: String? = null
)

data class VerifiedSubscription(
    val sessionToken: String?,
    val expiresAt: String?,
    val subscription: SubscriptionInfo?,
    val quota: QuotaSnapshot,
    val aviso80: Boolean
)

data class SubscriptionStatus(
    val estado: String,
    val subscription: SubscriptionInfo?,
    val quota: QuotaSnapshot,
    val aviso80: Boolean,
    val manualFallback: Boolean,
    val byokFallback: Boolean
)

data class AiChatMessage(
    val rol: String,
    val texto: String
)

data class AiChatRequest(
    val modo: String,
    val paisFiscal: String?,
    val monedaDefecto: String?,
    val mensajes: List<AiChatMessage>,
    val contextoResumen: String? = null,
    /** Se reutiliza en el reintento tras TOKEN_INVALIDO; si es null, el cliente genera UUID v4. */
    val idempotencyKey: String? = null
)

data class AiFile(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String
)

data class AiProxyResponse(
    val text: String,
    val rawJson: String?,
    val quota: QuotaSnapshot
)

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>

    /**
     * [httpStatus] 0 = error de red/timeout. [code] es el código estable del contrato
     * (`REAUTH_REQUIRED`, `TOKEN_INVALIDO`, `SIN_SUSCRIPCION`, `CUOTA_AGOTADA`,
     * `ENTRADA_INVALIDA`, …).
     */
    data class Failure(
        val httpStatus: Int,
        val code: String?,
        val message: String,
        val quota: QuotaSnapshot? = null
    ) : ApiResult<Nothing>
}

/** Cliente de los endpoints `/v2` (cuenta, suscripción y proxy IA). */
interface FinAiApiClient {

    suspend fun getProfile(idToken: String): ApiResult<AccountProfile>

    suspend fun updateProfile(
        idToken: String,
        profileType: AccountProfileType
    ): ApiResult<AccountProfile>

    suspend fun deleteAccount(idToken: String): ApiResult<Unit>

    suspend fun verifySubscription(
        idToken: String,
        request: VerifySubscriptionRequest
    ): ApiResult<VerifiedSubscription>

    /**
     * Renueva el token de sesión (24 h) con el Firebase ID token y la suscripción vinculada a
     * la cuenta, sin depender de la compra local de Play. Es la vía de un segundo móvil.
     */
    /**
     * [recover] solo se envía tras la confirmación explícita de «Recuperar este móvil»: con
     * los 3 slots ocupados, sin él el servidor responde `403 DISPOSITIVO_NO_VINCULADO`.
     */
    suspend fun renewSession(
        idToken: String,
        recover: Boolean = false
    ): ApiResult<VerifiedSubscription>

    /**
     * Comprueba sin mutar si este móvil sigue entre los 3 slots vinculados. No emite token ni
     * actualiza `visto_en_ms`. `403 DISPOSITIVO_NO_VINCULADO` significa que fue expulsado.
     */
    suspend fun checkDeviceSlot(idToken: String): ApiResult<Unit>

    suspend fun subscriptionStatus(
        sessionToken: String,
        refresh: Boolean = false,
        purchaseToken: String? = null
    ): ApiResult<SubscriptionStatus>

    suspend fun chat(sessionToken: String, request: AiChatRequest): ApiResult<AiProxyResponse>

    suspend fun ocr(
        sessionToken: String,
        file: AiFile,
        metadataJson: String,
        idempotencyKey: String? = null
    ): ApiResult<AiProxyResponse>
}
