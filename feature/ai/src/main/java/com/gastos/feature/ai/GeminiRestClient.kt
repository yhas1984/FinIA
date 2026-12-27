package com.gastos.feature.ai

import com.gastos.extension.SafeLog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.catch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal data class GeminiTextPart(val text: String)

internal data class GeminiInlineDataPart(
    val mimeType: String,
    val data: String,
    val byteCount: Int = 0
)

internal data class GeminiContent(
    val role: String,
    val textParts: List<GeminiTextPart> = emptyList(),
    val inlineDataParts: List<GeminiInlineDataPart> = emptyList()
)

internal data class GeminiGenerateRequest(
    val apiKey: String,
    val systemInstruction: String,
    val contents: List<GeminiContent>,
    val generationConfig: GeminiGenerationConfig? = null
)

internal data class GeminiGenerationConfig(
    val thinkingLevel: String? = null,
    val responseMimeType: String? = null,
    val responseSchema: JSONObject? = null,
    val mediaResolution: String? = null
)

internal enum class GeminiFailure { RECOVERABLE, DAILY_QUOTA, GLOBAL_QUOTA, AUTH, BAD_REQUEST, SAFETY, INVALID_OUTPUT, MODEL_UNAVAILABLE }
internal class GeminiApiException(val statusCode: Int, message: String,
    val category: GeminiFailure = GeminiFailure.RECOVERABLE, val retryAfterMillis: Long = 0,
    val diagnostics: String? = null) : IOException(message)

internal fun interface GeminiTransport {
    suspend fun execute(body: String, key: String, model: String, stream: Boolean, timeoutMillis: Long): okhttp3.Response
}

internal class GoogleGeminiTransport : GeminiTransport {
    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    override suspend fun execute(body: String, key: String, model: String, stream: Boolean, timeoutMillis: Long): okhttp3.Response {
        val action = if (stream) "streamGenerateContent?alt=sse" else "generateContent"
        val request = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/$model:$action")
            .header("x-goog-api-key", key).post(body.toRequestBody("application/json".toMediaType())).build()
        val call = client.newCall(request)
        call.timeout().timeout(timeoutMillis, TimeUnit.MILLISECONDS)
        currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        return runInterruptible(Dispatchers.IO) { call.execute() }
    }
}

@Singleton
class GeminiRestClient internal constructor(
    private val transport: GeminiTransport,
    private val wait: suspend (Long) -> Unit,
    private val nowMillis: () -> Long,
    private val log: (String, Long, String) -> Unit,
    private val availability: GeminiAvailability = GeminiAvailability()
) {
    @Inject constructor() : this(sharedTransport, { delay(it) }, { System.nanoTime() / 1_000_000L },
        { model, duration, category -> SafeLog.d("Gemini", "model=$model durationMs=$duration category=$category") },
        sharedAvailability)

    internal suspend fun generateContent(request: GeminiGenerateRequest, validate: (String) -> Boolean = { true }): String = withContext(Dispatchers.IO) {
        val budget = budget(request)
        withTimeoutOrNull(budget) {
            attempts(request, stream = false) { response ->
                val envelope = JSONObject(runInterruptible { response.body.string() })
                val text = envelope.extractCandidateText()
                if (text.isBlank() || !validate(text)) {
                    val candidate = envelope.optJSONArray("candidates")?.optJSONObject(0)
                    val finish = candidate?.optString("finishReason").orEmpty().filter { it in 'A'..'Z' || it == '_' }.take(48)
                    val diagnostics = "textChars=${text.length} candidates=${envelope.optJSONArray("candidates")?.length() ?: 0} finish=$finish parts=${candidate?.optJSONObject("content")?.optJSONArray("parts")?.length() ?: 0}"
                    throw GeminiApiException(200, "Invalid model output", GeminiFailure.INVALID_OUTPUT, diagnostics = diagnostics)
                }
                text
            }
        } ?: throw GeminiApiException(408, "Gemini operation timed out")
    }

    internal fun streamGenerateContent(request: GeminiGenerateRequest): Flow<String> = flow {
        var failure: Throwable? = null
        // Drain delivered fragments before reporting a terminal network/model error.
        // Throwing upstream of flowOn can cancel its channel and lose buffered text.
        streamChunks(request).catch { error ->
            if (error is CancellationException) throw error
            failure = error
        }.flowOn(Dispatchers.IO).collect { emit(it) }
        failure?.let { throw it }
    }

    private fun streamChunks(request: GeminiGenerateRequest): Flow<String> = flow {
        var emitted = false
        val completed = withTimeoutOrNull(budget(request)) {
            attempts(request, stream = true, mayRetry = { !emitted }) { response ->
                val reader = response.body.charStream().buffered()
                var event = StringBuilder()
                var finished = false
                val bufferedCommand = StringBuilder()
                var structured: Boolean? = null
                var receivedText = false
                suspend fun publish() {
                    val raw = event.toString()
                    event = StringBuilder()
                    if (raw == "[DONE]") { finished = true; return }
                    if (raw.isBlank()) return
                    val chunk = JSONObject(raw)
                    val finish = chunk.optJSONArray("candidates")?.optJSONObject(0)?.optString("finishReason").orEmpty()
                    val text = chunk.extractCandidateText()
                    if (text.isNotEmpty()) {
                        receivedText = receivedText || text.isNotBlank()
                        if (structured == null && text.isNotBlank()) {
                            val first: Char = text.trimStart().first()
                            structured = first == '{' || first == '`'
                        }
                        if (structured == false) { emitted = true; emit(text) }
                        else bufferedCommand.append(text)
                    }
                    if (finish == "STOP") finished = true
                    else if (finish.isNotBlank()) throw GeminiApiException(200, "Incomplete response", GeminiFailure.INVALID_OUTPUT)
                }
                // STOP/[DONE] completes the response even if Google keeps the socket open.
                while (!finished) {
                    currentCoroutineContext().ensureActive()
                    val line = runInterruptible(Dispatchers.IO) { reader.readLine() } ?: break
                    if (line.isBlank()) publish()
                    else if (line.startsWith("data:")) event.append(line.removePrefix("data:").trim())
                }
                publish()
                if (!receivedText || !finished) throw GeminiApiException(200, "Incomplete response", GeminiFailure.INVALID_OUTPUT)
                if (structured != false) {
                    // No command fragment has reached the UI or persistence, so a broken
                    // response can safely use the next model without duplicating a movement.
                    try { CommandResponseEnvelope.parse(bufferedCommand.toString()) }
                    catch (_: Exception) { throw GeminiApiException(200, "Invalid command output", GeminiFailure.INVALID_OUTPUT) }
                    emitted = true
                    emit(bufferedCommand.toString())
                }
            }
            true
        }
        if (completed == null) throw GeminiApiException(408, "Gemini operation timed out")
    }

    private suspend fun <T> attempts(request: GeminiGenerateRequest, stream: Boolean,
        mayRetry: () -> Boolean = { true }, consume: suspend (okhttp3.Response) -> T): T {
        val deadline: Long = nowMillis() + budget(request)
        val isOcr: Boolean = isImageRequest(request)
        val attemptLimit: Long = if (isOcr) OCR_ATTEMPT_MS else TEXT_ATTEMPT_MS
        val key: String = java.security.MessageDigest.getInstance("SHA-256").digest(request.apiKey.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val candidates: List<String> = availability.candidates(key, MODELS, nowMillis())
        // Reuse the complete, unchanged payload, including every page and the original OCR schema.
        val body: String = request.toJson().toString()
        var last: GeminiApiException? = null
        for (model: String in candidates) {
            currentCoroutineContext().ensureActive()
            if (model !in availability.candidates(key, MODELS, nowMillis())) continue
            val started: Long = nowMillis()
            val remaining: Long = deadline - started
            if (remaining <= 0) throw GeminiApiException(408, "Gemini operation timed out")
            try {
                val response: okhttp3.Response = transport.execute(body, request.apiKey, model, stream,
                    minOf(attemptLimit, remaining))
                val value: T = response.use {
                    if (!it.isSuccessful) throw classifyError(it.code, runInterruptible { it.body.string() }, it.header("Retry-After"))
                    consume(it)
                }
                log(model, nowMillis() - started, "SUCCESS")
                availability.recovered(key, model, started)
                return value
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                val failure: GeminiApiException = when (error) {
                    is GeminiApiException -> error
                    is java.io.InterruptedIOException -> GeminiApiException(408, "Reading timed out")
                    is IOException -> GeminiApiException(503, "Connection interrupted")
                    is org.json.JSONException -> GeminiApiException(200, "Invalid model output", GeminiFailure.INVALID_OUTPUT)
                    else -> throw error
                }
                log(model, nowMillis() - started,
                    "${failure.category.name} status=${failure.statusCode}" + (failure.diagnostics?.let { " $it" } ?: ""))
                availability.record(key, model, failure, nowMillis())
                if (!mayRetry() || failure.category in setOf(GeminiFailure.AUTH, GeminiFailure.BAD_REQUEST,
                        GeminiFailure.SAFETY, GeminiFailure.GLOBAL_QUOTA)) throw failure
                last = failure
                if (model == candidates.last()) throw failure
                // Switching models does not retry the same endpoint. Honor an explicit server delay.
                if (failure.category != GeminiFailure.DAILY_QUOTA && failure.retryAfterMillis > 0) {
                    if (failure.retryAfterMillis >= deadline - nowMillis()) throw failure
                    wait(failure.retryAfterMillis)
                }
            }
        }
        throw checkNotNull(last)
    }

    private fun isImageRequest(request: GeminiGenerateRequest): Boolean = request.contents.any { it.inlineDataParts.isNotEmpty() }
    private fun budget(request: GeminiGenerateRequest): Long = if (isImageRequest(request)) 135_000L else 54_000L

    private fun JSONObject.extractCandidateText(): String {
        optJSONObject("error")?.let { throw classifyError(it.optInt("code", 503), toString(), null) }
        if (optJSONObject("promptFeedback")?.optString("blockReason").orEmpty().isNotBlank())
            throw GeminiApiException(400, "Response blocked by safety policy", GeminiFailure.SAFETY)
        val candidate = optJSONArray("candidates")?.optJSONObject(0) ?: return ""
        if (candidate.optString("finishReason") in setOf("SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY"))
            throw GeminiApiException(400, "Response blocked by safety policy", GeminiFailure.SAFETY)
        val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        return buildString {
            for (index in 0 until parts.length()) {
                val part = parts.optJSONObject(index) ?: continue
                if (!part.optBoolean("thought", false)) this@buildString.append(part.optString("text"))
            }
        }
    }

    internal companion object {
        const val PRIMARY_MODEL = "gemini-helium"
        const val FALLBACK_MODEL = "gemini-3.8-flash"
        const val LITE_FALLBACK_MODEL = "gemini-3.5-flash-lite"
        private val MODELS: List<String> = listOf(PRIMARY_MODEL, FALLBACK_MODEL, LITE_FALLBACK_MODEL)
        private const val TEXT_ATTEMPT_MS: Long = 18_000L
        private const val OCR_ATTEMPT_MS: Long = 45_000L
        private val sharedAvailability: GeminiAvailability = GeminiAvailability()
        private val sharedTransport: GoogleGeminiTransport by lazy { GoogleGeminiTransport() }
        internal fun classifyError(status: Int, raw: String?, retryAfter: String?): GeminiApiException {
            val error = runCatching { JSONObject(raw.orEmpty()).optJSONObject("error") }.getOrNull()
            val details = error?.optJSONArray("details")
            var retry = retryAfter?.toDoubleOrNull()?.times(1000)?.toLong() ?: 0L
            if (retryAfter != null && retry == 0L) {
                retry = runCatching { java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
                    .parse(retryAfter)!!.time - System.currentTimeMillis() }.getOrDefault(0L)
            }
            var daily = false
            var global = false
            var invalidCredential = false
            var modelViolation: Boolean = false
            for (index in 0 until (details?.length() ?: 0)) {
                val detail = details!!.optJSONObject(index) ?: continue
                if (detail.optString("reason") in setOf("API_KEY_INVALID", "API_KEY_EXPIRED")) invalidCredential = true
                detail.optString("retryDelay").removeSuffix("s").toDoubleOrNull()?.let { retry = maxOf(retry, (it * 1000).toLong()) }
                val violations = detail.optJSONArray("violations")
                for (v in 0 until (violations?.length() ?: 0)) {
                    val violation = violations!!.optJSONObject(v) ?: continue
                    val metric = (violation.optString("quotaId") + violation.optString("quotaMetric")).lowercase()
                    val perDay = "perday" in metric || "per_day" in metric
                    val model = violation.optJSONObject("quotaDimensions")?.optString("model").orEmpty()
                    if (model.isNotBlank()) modelViolation = true
                    if (perDay && model.isNotBlank()) daily = true
                    if (perDay && model.isBlank() || "spend" in metric || "billing" in metric) global = true
                }
            }
            if (status == 429 && !modelViolation) {
                val message: String = error?.optString("message").orEmpty().lowercase()
                if (listOf("spend limit", "spending cap", "billing account", "billing is disabled",
                        "billing disabled").any { it in message }) global = true
            }
            val category = when {
                status == 401 || status == 403 || invalidCredential -> GeminiFailure.AUTH
                status == 400 -> GeminiFailure.BAD_REQUEST
                status == 404 -> GeminiFailure.MODEL_UNAVAILABLE
                status == 429 && global -> GeminiFailure.GLOBAL_QUOTA
                status == 429 && daily -> GeminiFailure.DAILY_QUOTA
                status == 408 || status == 429 || status in 500..599 -> GeminiFailure.RECOVERABLE
                else -> GeminiFailure.BAD_REQUEST
            }
            return GeminiApiException(status, "Gemini: ${category.name} ($status)", category, retry.coerceAtLeast(0))
        }
    }
    private fun GeminiGenerateRequest.toJson(): JSONObject = JSONObject().apply {
        put(
            "systemInstruction",
            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
        )
        put("contents", JSONArray().apply {
            contents.forEach { content ->
                put(JSONObject().apply {
                    put("role", content.role)
                    put("parts", JSONArray().apply {
                        content.textParts.forEach { part -> put(JSONObject().put("text", part.text)) }
                        content.inlineDataParts.forEach { part ->
                            put(
                                JSONObject().put(
                                    "inlineData",
                                    JSONObject()
                                        .put("mimeType", part.mimeType)
                                        .put("data", part.data)
                                )
                            )
                        }
                    })
                })
            }
        })
        generationConfig?.let { config ->
            put("generationConfig", JSONObject().apply {
                config.thinkingLevel?.let { level ->
                    put("thinkingConfig", JSONObject().put("thinkingLevel", level))
                }
                config.responseMimeType?.let { mimeType -> put("responseMimeType", mimeType) }
                config.responseSchema?.let { schema -> put("responseSchema", schema) }
                config.mediaResolution?.let { resolution -> put("mediaResolution", resolution) }
            })
        }
    }

}
