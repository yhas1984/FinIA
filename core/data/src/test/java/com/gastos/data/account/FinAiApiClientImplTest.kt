package com.gastos.data.account

import com.gastos.repository.AiChatMessage
import com.gastos.repository.AiChatRequest
import com.gastos.repository.AiFile
import com.gastos.repository.ApiResult
import com.gastos.repository.VerifySubscriptionRequest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FinAiApiClientImplTest {

    private lateinit var server: MockWebServer
    private lateinit var client: FinAiApiClientImpl

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = FinAiApiClientImpl(
            baseUrl = server.url("/").toString().trimEnd('/'),
            packageName = "com.gastos.ingresos.dev",
            httpClient = OkHttpClient(),
            deviceInstanceId = "device-hash",
            allowInsecure = true
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `delete account maps reauth required`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(401).setBody(
                """{"ok":false,"codigo":"REAUTH_REQUIRED","mensaje":"Vuelve a iniciar sesión"}"""
            )
        )

        val result = client.deleteAccount("id-token")

        assertTrue(result is ApiResult.Failure)
        result as ApiResult.Failure
        assertEquals(401, result.httpStatus)
        assertEquals("REAUTH_REQUIRED", result.code)
    }

    @Test
    fun `verify subscription reads session token and quota headers`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("X-FinAI-Periodo", "2026-12-08_2027-01-08")
                .setHeader("X-FinAI-Escaneos-Restantes", "148")
                .setHeader("X-FinAI-Consultas-Restantes", "150")
                .setHeader("X-FinAI-Aviso-80", "false")
                .setHeader("X-FinAI-Fecha-Reinicio", "2027-01-08T12:00:00Z")
                .setBody(
                    """{"ok":true,"session_token":"session-1","expira_en":"2026-12-09T12:00:00Z",
                       "suscripcion":{"product_id":"finai_ai_150","base_plan_id":"mensual","estado":"ACTIVA"},
                       "cuota_restante":{"escaneos":150,"consultas":150},"aviso_80_por_ciento":false}"""
                )
        )

        val result = client.verifySubscription(
            "id-token",
            VerifySubscriptionRequest(
                packageName = "com.gastos.ingresos.dev",
                productType = "subs",
                productId = "finai_ai_150",
                basePlanId = "mensual",
                purchaseToken = "purchase-token-1234567890"
            )
        )

        assertTrue(result is ApiResult.Success)
        val value = (result as ApiResult.Success).value
        assertEquals("session-1", value.sessionToken)
        assertEquals("finai_ai_150", value.subscription?.productId)
        assertEquals(148, value.quota.escaneosRestantes)
        val request = server.takeRequest()
        assertEquals("/v2/subscriptions/verify", request.path)
        assertEquals("device-hash", request.getHeader("X-Device-Instance-Id"))
        assertTrue(request.body.readUtf8().contains("\"purchase_token\""))
    }

    @Test
    fun `renew session uses the firebase token and reads the paid period end`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"session_token":"session-2","expira_en":"2026-12-10T12:00:00Z",
                   "suscripcion":{"product_id":"finai_ai_150","base_plan_id":"mensual",
                   "estado":"ACTIVA","fin_periodo_play":"2027-01-08T12:00:00Z"},
                   "cuota_restante":{"escaneos":149,"consultas":150}}"""
            )
        )

        val result = client.renewSession("firebase-id-token")

        assertTrue(result is ApiResult.Success)
        val value = (result as ApiResult.Success).value
        assertEquals("session-2", value.sessionToken)
        assertEquals("2027-01-08T12:00:00Z", value.subscription?.finPeriodoPlay)
        assertEquals(149, value.quota.escaneosRestantes)
        val request = server.takeRequest()
        assertEquals("/v2/subscriptions/session", request.path)
        assertEquals("Bearer firebase-id-token", request.getHeader("Authorization"))
        assertEquals("device-hash", request.getHeader("X-Device-Instance-Id"))
    }

    @Test
    fun `renew session maps the device limit error`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(403).setBody(
                """{"ok":false,"codigo":"LIMITE_DISPOSITIVOS","mensaje":"3 dispositivos"}"""
            )
        )

        val result = client.renewSession("firebase-id-token")

        assertTrue(result is ApiResult.Failure)
        result as ApiResult.Failure
        assertEquals(403, result.httpStatus)
        assertEquals("LIMITE_DISPOSITIVOS", result.code)
        assertEquals("device-hash", server.takeRequest().getHeader("X-Device-Instance-Id"))
    }

    @Test
    fun `renew session with recovery sends the explicit confirmation`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"session_token":"session-3","expira_en":"2026-12-10T12:00:00Z"}"""
            )
        )

        val result = client.renewSession("firebase-id-token", recover = true)

        assertTrue(result is ApiResult.Success)
        val request = server.takeRequest()
        assertEquals("/v2/subscriptions/session?recover=true", request.path)
        assertEquals("device-hash", request.getHeader("X-Device-Instance-Id"))
    }

    @Test
    fun `check device slot sends the device header and never asks for a session`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"vinculado":true}"""))

        val result = client.checkDeviceSlot("firebase-id-token")

        assertTrue(result is ApiResult.Success)
        val request = server.takeRequest()
        assertEquals("/v2/subscriptions/device", request.path)
        assertEquals("GET", request.method)
        assertEquals("Bearer firebase-id-token", request.getHeader("Authorization"))
        assertEquals("device-hash", request.getHeader("X-Device-Instance-Id"))
        assertEquals("com.gastos.ingresos.dev", request.getHeader("X-App-Package"))
    }

    @Test
    fun `check device slot maps an evicted device`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(403).setBody(
                """{"ok":false,"codigo":"DISPOSITIVO_NO_VINCULADO","mensaje":"Ya no está"}"""
            )
        )

        val result = client.checkDeviceSlot("firebase-id-token")

        assertTrue(result is ApiResult.Failure)
        result as ApiResult.Failure
        assertEquals(403, result.httpStatus)
        assertEquals("DISPOSITIVO_NO_VINCULADO", result.code)
    }

    @Test
    fun `chat sends idempotency and package headers and extracts response text`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"respuesta":"hola"}"""))

        val result = client.chat(
            "session-1",
            AiChatRequest("chat", "ES", "EUR", listOf(AiChatMessage("user", "hola")))
        )

        assertTrue(result is ApiResult.Success)
        assertEquals("hola", (result as ApiResult.Success).value.text)
        val request = server.takeRequest()
        assertNotNull(request.getHeader("X-Idempotency-Key"))
        assertTrue(request.getHeader("X-Idempotency-Key")!!.matches(UUID_V4))
        assertEquals("com.gastos.ingresos.dev", request.getHeader("X-App-Package"))
        assertEquals("Bearer session-1", request.getHeader("Authorization"))
        assertEquals("device-hash", request.getHeader("X-Device-Instance-Id"))
    }

    @Test
    fun `quota exhausted maps 429 and 80 percent headers`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(429)
                .setHeader("X-FinAI-Escaneos-Restantes", "0")
                .setHeader("X-FinAI-Consultas-Restantes", "140")
                .setHeader("X-FinAI-Aviso-80", "true")
                .setBody("""{"ok":false,"codigo":"CUOTA_AGOTADA","mensaje":"Cuota agotada"}""")
        )

        val result = client.chat("session-1", AiChatRequest("query", "ES", "EUR", listOf(AiChatMessage("user", "gastos"))))

        assertTrue(result is ApiResult.Failure)
        result as ApiResult.Failure
        assertEquals(429, result.httpStatus)
        assertEquals("CUOTA_AGOTADA", result.code)
        assertEquals(0, result.quota?.escaneosRestantes)
        assertTrue(result.quota?.aviso80 == true)
    }

    @Test
    fun `subscription status maps invalid entry and subscription missing`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"codigo":"ENTRADA_INVALIDA","mensaje":"Falta la clave"}"""))
        val invalid = client.chat("session-1", AiChatRequest("chat", "ES", "EUR", listOf(AiChatMessage("user", "x"))))
        assertEquals("ENTRADA_INVALIDA", (invalid as ApiResult.Failure).code)

        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"codigo":"SIN_SUSCRIPCION","mensaje":"Sin suscripción"}"""))
        val forbidden = client.chat("session-1", AiChatRequest("chat", "ES", "EUR", listOf(AiChatMessage("user", "x"))))
        assertEquals("SIN_SUSCRIPCION", (forbidden as ApiResult.Failure).code)
    }

    @Test
    fun `ocr sends multipart with file and metadata`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"respuesta":"{\"total\":1}"}"""))

        val result = client.ocr(
            "session-1",
            AiFile("pdf-bytes".toByteArray(), "documento.pdf", "application/pdf"),
            """{"pais_fiscal":"ES"}"""
        )

        assertTrue(result is ApiResult.Success)
        val request = server.takeRequest()
        assertEquals("/v2/ai/ocr", request.path)
        val body = request.body.readUtf8()
        assertTrue(body.contains("name=\"archivo\""))
        assertTrue(body.contains("name=\"metadata\""))
        assertTrue(body.contains("pais_fiscal"))
        assertEquals("com.gastos.ingresos.dev", request.getHeader("X-App-Package"))
        assertEquals("device-hash", request.getHeader("X-Device-Instance-Id"))
    }

    @Test
    fun `subscription status sends the device header`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"estado":"ACTIVA","suscripcion":{"product_id":"finai_ai_150","estado":"ACTIVA"}}"""
            )
        )

        val result = client.subscriptionStatus("session-1", refresh = false, purchaseToken = null)

        assertTrue(result is ApiResult.Success)
        val request = server.takeRequest()
        assertEquals("/v2/subscriptions/status", request.path)
        assertEquals("Bearer session-1", request.getHeader("Authorization"))
        assertEquals("device-hash", request.getHeader("X-Device-Instance-Id"))
    }

    @Test
    fun `delete account requires ok true or deleted status`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":false}"""))
        val rejected = client.deleteAccount("id-token")
        assertTrue(rejected is ApiResult.Failure)
        assertEquals("CONFIRMACION_INVALIDA", (rejected as ApiResult.Failure).code)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"status":"deleted"}"""))
        assertTrue(client.deleteAccount("id-token") is ApiResult.Success)
    }

    @Test
    fun `chat messages use rol and texto objects`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"respuesta":"ok"}"""))
        client.chat(
            "session-1",
            AiChatRequest(
                modo = "chat",
                paisFiscal = "ES",
                monedaDefecto = "EUR",
                mensajes = listOf(AiChatMessage("user", "hola"), AiChatMessage("model", "respuesta"))
            )
        )
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"rol\":\"user\""))
        assertTrue(body.contains("\"texto\":\"hola\""))
        assertTrue(body.contains("\"rol\":\"model\""))
    }

    private companion object {
        val UUID_V4 = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
    }
}
