package com.gastos.data.account

import android.content.Context
import com.gastos.domain.account.AccountProfileType
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.domain.account.SubscriptionInfo
import com.gastos.repository.AccountProfile
import com.gastos.repository.AiChatRequest
import com.gastos.repository.AiFile
import com.gastos.repository.AiProxyResponse
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.SubscriptionStatus
import com.gastos.repository.VerifiedSubscription
import com.gastos.repository.VerifySubscriptionRequest
import com.gastos.data.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FinAiApiClientImpl internal constructor(
    private val baseUrl: String,
    private val packageName: String,
    private val httpClient: OkHttpClient,
    private val deviceInstanceId: String? = null,
    private val allowInsecure: Boolean = false
) : FinAiApiClient {

    init {
        require(allowInsecure || baseUrl.startsWith("https://")) {
            "FINAI_API_BASE_URL debe usar https:// en release."
        }
    }

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        baseUrl = BuildConfig.FINAI_API_BASE_URL.trimEnd('/'),
        packageName = context.packageName,
        httpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build(),
        deviceInstanceId = DeviceInstanceIdProvider.get(context),
        allowInsecure = BuildConfig.DEBUG
    )

    override suspend fun getProfile(idToken: String): ApiResult<AccountProfile> =
        authorizedGet("/v2/account/profile", idToken).map { payload ->
            val body = payload.json
            AccountProfile(
                uid = body.optStringOrNull("uid"),
                email = body.optStringOrNull("email"),
                authProviders = body.optJSONArray("auth_providers").toStringList(),
                profileType = body.optStringOrNull("profile_type"),
                hasProLegacy = body.optBoolean("has_pro_legacy", false),
                subscriptionStatus = body.optStringOrNull("subscription_status")
            )
        }

    override suspend fun updateProfile(
        idToken: String,
        profileType: AccountProfileType
    ): ApiResult<AccountProfile> = authorizedJson(
        method = "PUT",
        path = "/v2/account/profile",
        idToken = idToken,
        body = JSONObject().put("profile_type", profileType.wireValue)
    ).map { payload ->
        val body = payload.json
        AccountProfile(
            uid = body.optStringOrNull("uid"),
            email = body.optStringOrNull("email"),
            authProviders = body.optJSONArray("auth_providers").toStringList(),
            profileType = body.optStringOrNull("profile_type"),
            hasProLegacy = body.optBoolean("has_pro_legacy", false),
            subscriptionStatus = body.optStringOrNull("subscription_status")
        )
    }

    override suspend fun deleteAccount(idToken: String): ApiResult<Unit> {
        return when (val result = authorizedJson("DELETE", "/v2/account", idToken, body = null)) {
            is ApiResult.Success -> {
                val json = result.value.json
                if (json.optBoolean("ok", false) || json.optString("status") == "deleted") {
                    ApiResult.Success(Unit)
                } else {
                    ApiResult.Failure(
                        httpStatus = 200,
                        code = "CONFIRMACION_INVALIDA",
                        message = "El servidor no confirmó el borrado de la cuenta."
                    )
                }
            }
            is ApiResult.Failure -> result
        }
    }

    override suspend fun verifySubscription(
        idToken: String,
        request: VerifySubscriptionRequest
    ): ApiResult<VerifiedSubscription> {
        val body = JSONObject()
            .put("package_name", request.packageName)
            .put("product_type", request.productType)
            .put("product_id", request.productId)
            .put("purchase_token", request.purchaseToken)
            .apply {
                request.basePlanId?.let { put("base_plan_id", it) }
                request.playIntegrityToken?.let { put("play_integrity_token", it) }
            }
        return authorizedJson(
            "POST",
            "/v2/subscriptions/verify",
            idToken,
            body,
            extraHeaders = deviceInstanceId?.let { mapOf("X-Device-Instance-Id" to it) }.orEmpty()
        ).map { payload -> payload.toVerifiedSubscription() }
    }

    override suspend fun renewSession(
        idToken: String,
        recover: Boolean
    ): ApiResult<VerifiedSubscription> =
        authorizedJson(
            "POST",
            if (recover) "/v2/subscriptions/session?recover=true" else "/v2/subscriptions/session",
            idToken,
            body = JSONObject(),
            // La ruta de recuperación también respeta el límite de 3 dispositivos de /verify.
            extraHeaders = deviceInstanceId?.let { mapOf("X-Device-Instance-Id" to it) }.orEmpty()
        ).map { payload -> payload.toVerifiedSubscription() }

    override suspend fun checkDeviceSlot(idToken: String): ApiResult<Unit> =
        authorizedJson(
            "GET",
            "/v2/subscriptions/device",
            idToken,
            body = null,
            extraHeaders = deviceInstanceId?.let { mapOf("X-Device-Instance-Id" to it) }.orEmpty()
        ).map { Unit }

    private fun ApiPayload.toVerifiedSubscription(): VerifiedSubscription {
        val json = this.json
        return VerifiedSubscription(
            sessionToken = json.optStringOrNull("session_token"),
            expiresAt = json.optStringOrNull("expira_en"),
            subscription = parseSubscription(json),
            quota = parseQuota(json, quota),
            aviso80 = quota.aviso80 || json.optBoolean("aviso_80_por_ciento", false)
        )
    }

    override suspend fun subscriptionStatus(
        sessionToken: String,
        refresh: Boolean,
        purchaseToken: String?
    ): ApiResult<SubscriptionStatus> = withContext(Dispatchers.IO) {
        val path = if (refresh) "/v2/subscriptions/status?refrescar=true" else "/v2/subscriptions/status"
        val request = Request.Builder()
            .url(url(path))
            .get()
            .header("Authorization", "Bearer $sessionToken")
            .apply {
                deviceInstanceId?.let { header("X-Device-Instance-Id", it) }
                purchaseToken?.let { header("X-Purchase-Token", it) }
            }
            .build()
        call(request).map { payload ->
            val body = payload.json
            SubscriptionStatus(
                estado = body.optStringOrNull("estado") ?: parseSubscription(body)?.estado.orEmpty(),
                subscription = parseSubscription(body),
                quota = parseQuota(body, payload.quota),
                aviso80 = payload.quota.aviso80 || body.optBoolean("aviso_80_por_ciento", false),
                manualFallback = body.optJSONObject("fallback")?.optBoolean("modo_manual_disponible") ?: true,
                byokFallback = body.optJSONObject("fallback")?.optBoolean("byok_disponible") ?: true
            )
        }
    }

    override suspend fun chat(
        sessionToken: String,
        request: AiChatRequest
    ): ApiResult<AiProxyResponse> {
        val body = JSONObject()
            .put("modo", request.modo)
            .put(
                "mensajes",
                org.json.JSONArray().apply {
                    request.mensajes.forEach { message ->
                        put(JSONObject().put("rol", message.rol).put("texto", message.texto))
                    }
                }
            )
            .apply {
                request.paisFiscal?.let { put("pais_fiscal", it) }
                request.monedaDefecto?.let { put("moneda_defecto", it) }
                request.contextoResumen?.let { put("contexto_resumen", it) }
            }
        return proxyJson("/v2/ai/chat", sessionToken, body, request.idempotencyKey)
    }

    override suspend fun ocr(
        sessionToken: String,
        file: AiFile,
        metadataJson: String,
        idempotencyKey: String?
    ): ApiResult<AiProxyResponse> = withContext(Dispatchers.IO) {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "archivo",
                file.fileName,
                file.bytes.toRequestBody(file.mimeType.toMediaType())
            )
            .addFormDataPart("metadata", metadataJson)
            .build()
        val request = Request.Builder()
            .url(url("/v2/ai/ocr"))
            .post(multipart)
            .header("Authorization", "Bearer $sessionToken")
            .header("X-Idempotency-Key", idempotencyKey ?: UUID.randomUUID().toString())
            .header("X-App-Package", packageName)
            .apply { deviceInstanceId?.let { header("X-Device-Instance-Id", it) } }
            .build()
        call(request).map(::proxyResponse)
    }

    private suspend fun proxyJson(
        path: String,
        sessionToken: String,
        body: JSONObject,
        idempotencyKey: String?
    ): ApiResult<AiProxyResponse> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url(path))
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $sessionToken")
            .header("X-Idempotency-Key", idempotencyKey ?: UUID.randomUUID().toString())
            .header("X-App-Package", packageName)
            .apply { deviceInstanceId?.let { header("X-Device-Instance-Id", it) } }
            .build()
        call(request).map(::proxyResponse)
    }

    private suspend fun authorizedGet(path: String, idToken: String): ApiResult<ApiPayload> =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url(path))
                .get()
                .header("Authorization", "Bearer $idToken")
                .header("X-App-Package", packageName)
                .build()
            call(request)
        }

    private suspend fun authorizedJson(
        method: String,
        path: String,
        idToken: String,
        body: JSONObject?,
        extraHeaders: Map<String, String> = emptyMap()
    ): ApiResult<ApiPayload> = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url(path))
            .header("Authorization", "Bearer $idToken")
            .header("X-App-Package", packageName)
        extraHeaders.forEach { (name, value) -> builder.header(name, value) }
        if (body == null) {
            builder.method(method, null)
        } else {
            builder.method(method, body.toString().toRequestBody(JSON_MEDIA_TYPE))
        }
        call(builder.build())
    }

    /** Ejecuta la llamada y traduce HTTP/JSON a [ApiResult], sin lanzar excepciones de red. */
    private fun call(request: Request): ApiResult<ApiPayload> = try {
        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrNull()
            val headerQuota = parseQuota(json = null, headerQuota = null, response = response)
            val quota = parseQuota(json, headerQuota)
            if (response.isSuccessful) {
                ApiResult.Success(ApiPayload(json ?: JSONObject(), quota))
            } else {
                ApiResult.Failure(
                    httpStatus = response.code,
                    code = json?.optStringOrNull("codigo"),
                    message = json?.optStringOrNull("mensaje") ?: "Error HTTP ${response.code}",
                    quota = quota.takeIf { it != QuotaSnapshot() }
                )
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        ApiResult.Failure(0, "NETWORK", "Sin conexión con FinAI. Revisa tu red e inténtalo de nuevo.")
    }

    private fun proxyResponse(payload: ApiPayload): AiProxyResponse {
        val text = extractText(payload.json)
        return AiProxyResponse(
            text = text,
            rawJson = payload.json.toString(),
            quota = parseQuota(payload.json, payload.quota)
        )
    }

    private fun extractText(json: JSONObject): String {
        listOf("respuesta", "texto", "message", "content", "resultado", "respuesta_texto")
            .forEach { key -> json.optStringOrNull(key)?.let { return it } }
        val candidates = json.optJSONArray("candidates")
        if (candidates != null && candidates.length() > 0) {
            val first = candidates.optJSONObject(0)
            val parts = first?.optJSONObject("content")?.optJSONArray("parts")
            if (parts != null && parts.length() > 0) {
                parts.optJSONObject(0)?.optStringOrNull("text")?.let { return it }
            }
        }
        return json.toString()
    }

    private fun parseSubscription(json: JSONObject): SubscriptionInfo? {
        val subscription = json.optJSONObject("suscripcion") ?: json
        val productId = subscription.optStringOrNull("product_id") ?: return null
        return SubscriptionInfo(
            productId = productId,
            basePlanId = subscription.optStringOrNull("base_plan_id"),
            estado = subscription.optStringOrNull("estado") ?: "DESCONOCIDA",
            autoRenovacion = subscription.optBooleanOrNull("auto_renovacion"),
            finPeriodoPlay = subscription.optStringOrNull("fin_periodo_play")
        )
    }

    private fun parseQuota(
        json: JSONObject?,
        headerQuota: QuotaSnapshot? = null,
        response: Response? = null
    ): QuotaSnapshot {
        val bodyQuota = json?.optJSONObject("cuota_restante")
        fun header(name: String): String? = response?.header(name)
        fun intHeader(name: String): Int? = header(name)?.toIntOrNull()
        val aviso = header("X-FinAI-Aviso-80")?.equals("true", ignoreCase = true)
            ?: headerQuota?.aviso80
            ?: json?.optBoolean("aviso_80_por_ciento", false)
            ?: false
        return QuotaSnapshot(
            periodo = header("X-FinAI-Periodo")
                ?: headerQuota?.periodo
                ?: json?.optStringOrNull("periodo"),
            escaneosRestantes = intHeader("X-FinAI-Escaneos-Restantes")
                ?: headerQuota?.escaneosRestantes
                ?: bodyQuota?.optIntOrNull("escaneos"),
            consultasRestantes = intHeader("X-FinAI-Consultas-Restantes")
                ?: headerQuota?.consultasRestantes
                ?: bodyQuota?.optIntOrNull("consultas"),
            aviso80 = aviso,
            fechaReinicio = header("X-FinAI-Fecha-Reinicio")
                ?: headerQuota?.fechaReinicio
                ?: json?.optStringOrNull("fecha_reinicio")
        )
    }

    private fun url(path: String): String = baseUrl.trimEnd('/') + path

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

private inline fun <T> ApiResult<ApiPayload>.map(transform: (ApiPayload) -> T): ApiResult<T> = when (this) {
    is ApiResult.Success -> ApiResult.Success(transform(value))
    is ApiResult.Failure -> this
}

private data class ApiPayload(val json: JSONObject, val quota: QuotaSnapshot)

private fun JSONObject.optStringOrNull(key: String): String? =
    optString(key).takeIf { it.isNotBlank() && it != "null" }

private fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null

private fun JSONObject.optBooleanOrNull(key: String): Boolean? =
    if (has(key) && !isNull(key)) optBoolean(key) else null

private fun org.json.JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }
}
