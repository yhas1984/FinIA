package com.gastos.feature.ai

import android.content.Context
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.AccountProfileType
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.repository.AccountProfile
import com.gastos.repository.AiChatRequest
import com.gastos.repository.AiConsentProvider
import com.gastos.repository.AiFile
import com.gastos.repository.AiProxyResponse
import com.gastos.repository.AiSessionProvider
import com.gastos.repository.ApiResult
import com.gastos.repository.CountryFiscalConfigRepository
import com.gastos.repository.CurrencyPreference
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.SubscriptionStatus
import com.gastos.repository.VerifiedSubscription
import com.gastos.repository.VerifySubscriptionRequest
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AIServiceManagedTest {

    private class FakeSession : AiSessionProvider {
        override val state = MutableStateFlow(
            AccountSessionState(sessionToken = "session-1", managedAiEnabled = true)
        )
        var refreshes = 0
        var lastQuota: QuotaSnapshot? = null
        var disabledReason: String? = null
        var lastNeedsRelink: Boolean? = null

        override suspend fun sessionToken(forceRefresh: Boolean): String? {
            if (forceRefresh) {
                refreshes++
                state.value = state.value.copy(sessionToken = "session-2")
            }
            return state.value.sessionToken
        }

        override suspend fun recordQuota(quota: QuotaSnapshot?) { lastQuota = quota }
        override suspend fun disableManaged(reason: String, needsRelink: Boolean) {
            disabledReason = reason
            lastNeedsRelink = needsRelink
            state.value = state.value.copy(managedAiEnabled = false, needsRelink = needsRelink)
        }
        override suspend fun enableManaged() { state.value = state.value.copy(managedAiEnabled = true) }
    }

    private class FakeApi(var responses: MutableList<ApiResult<AiProxyResponse>>) : FinAiApiClient {
        var calls = 0
        val requests = mutableListOf<AiChatRequest>()
        override suspend fun chat(sessionToken: String, request: AiChatRequest): ApiResult<AiProxyResponse> {
            calls++
            requests += request
            return responses.removeAt(0)
        }
        override suspend fun getProfile(idToken: String): ApiResult<AccountProfile> = error("not used")
        override suspend fun updateProfile(idToken: String, profileType: AccountProfileType): ApiResult<AccountProfile> = error("not used")
        override suspend fun deleteAccount(idToken: String): ApiResult<Unit> = error("not used")
        override suspend fun verifySubscription(idToken: String, request: VerifySubscriptionRequest): ApiResult<VerifiedSubscription> = error("not used")
        override suspend fun subscriptionStatus(sessionToken: String, refresh: Boolean, purchaseToken: String?): ApiResult<SubscriptionStatus> = error("not used")
        override suspend fun ocr(sessionToken: String, file: AiFile, metadataJson: String, idempotencyKey: String?): ApiResult<AiProxyResponse> = error("not used")
    }

    private class FakeConsent : AiConsentProvider {
        override suspend fun hasConsent(): Boolean = true
        override suspend fun setConsent(accepted: Boolean) = Unit
    }

    private fun service(api: FakeApi, session: FakeSession): Pair<AIService, GeminiRestClient> {
        val gemini = mockk<GeminiRestClient>(relaxed = true)
        coEvery { gemini.generateContent(any()) } returns """{"action":"chat","response":"byok"}"""
        val fiscal = mockk<CountryFiscalConfigRepository>(relaxed = true)
        coEvery { fiscal.getConfigByCountry(any()) } returns null
        val currency = mockk<CurrencyPreference>()
        every { currency.defaultCurrency } returns MutableStateFlow("EUR")
        val ai = AIService(
            context = mockk<Context>(relaxed = true),
            fiscalConfigRepository = fiscal,
            geminiRestClient = gemini,
            currencyPreference = currency,
            aiConsentProvider = FakeConsent(),
            finAiApiClient = api,
            aiSessionProvider = session
        )
        ai.setManagedAiEnabled(true)
        return ai to gemini
    }

    @Test
    fun `token invalid refreshes session once and retries the managed call`() = runBlocking {
        val session = FakeSession()
        val api = FakeApi(
            mutableListOf(
                ApiResult.Failure(401, "TOKEN_INVALIDO", "caducado"),
                ApiResult.Success(
                    AiProxyResponse(
                        text = """{"action":"chat","response":"ok"}""",
                        rawJson = null,
                        quota = QuotaSnapshot(escaneosRestantes = 149, consultasRestantes = 149, aviso80 = true)
                    )
                )
            )
        )
        val (ai, _) = service(api, session)

        val result = ai.processCommand("hola")

        assertTrue(result.success)
        assertEquals(2, api.calls)
        assertEquals(1, session.refreshes)
        assertTrue(session.lastQuota?.aviso80 == true)
        assertTrue(session.state.value.managedAiEnabled)
        assertEquals(2, api.requests.size)
        assertEquals(api.requests[0].idempotencyKey, api.requests[1].idempotencyKey)
        assertEquals(listOf("user"), api.requests[0].mensajes.map { it.rol })
    }

    @Test
    fun `quota exhausted disables managed mode and falls back to byok`() = runBlocking {
        val session = FakeSession()
        val api = FakeApi(
            mutableListOf(
                ApiResult.Failure(429, "CUOTA_AGOTADA", "Cuota agotada", QuotaSnapshot(escaneosRestantes = 0, aviso80 = true))
            )
        )
        val (ai, gemini) = service(api, session)
        ai.configureGemini("byok-key", "")

        val result = ai.processCommand("hola")

        assertTrue(result.success)
        assertEquals(1, api.calls)
        assertFalse(session.state.value.managedAiEnabled)
        assertTrue(session.disabledReason.orEmpty().contains("cuota", ignoreCase = true))
    }

    @Test
    fun `missing subscription without byok degrades cleanly`() = runBlocking {
        val session = FakeSession()
        val api = FakeApi(mutableListOf(ApiResult.Failure(403, "SIN_SUSCRIPCION", "Sin suscripción")))
        val (ai, _) = service(api, session)

        val result = ai.processCommand("hola")

        assertFalse(result.success)
        assertTrue(result.message.contains("suscripción", ignoreCase = true))
        assertFalse(session.state.value.managedAiEnabled)
    }

    @Test
    fun `invalid input is reported without retry or fallback`() = runBlocking {
        val session = FakeSession()
        val api = FakeApi(mutableListOf(ApiResult.Failure(400, "ENTRADA_INVALIDA", "Falta el archivo")))
        val (ai, _) = service(api, session)

        val result = ai.processCommand("hola")

        assertFalse(result.success)
        assertEquals("Falta el archivo", result.message)
        assertEquals(1, api.calls)
        assertEquals(0, session.refreshes)
    }

    @Test
    fun `second managed turn sends history as rol and texto`() = runBlocking {
        val session = FakeSession()
        val api = FakeApi(
            mutableListOf(
                ApiResult.Success(AiProxyResponse("""{"action":"chat","response":"primera"}""", null, QuotaSnapshot())),
                ApiResult.Success(AiProxyResponse("""{"action":"chat","response":"segunda"}""", null, QuotaSnapshot()))
            )
        )
        val (ai, _) = service(api, session)

        assertTrue(ai.processCommand("hola").success)
        assertTrue(ai.processCommand("y la semana pasada").success)

        val secondRequest = api.requests[1]
        assertEquals(listOf("user", "model", "user"), secondRequest.mensajes.map { it.rol })
        assertEquals("hola", secondRequest.mensajes[0].texto)
        assertTrue(secondRequest.mensajes[1].texto.contains("primera"))
        assertEquals("y la semana pasada", secondRequest.mensajes[2].texto)
    }

    @Test
    fun `managed subscription keeps six turns of history without pro`() = runBlocking {
        val session = FakeSession()
        val responses: MutableList<ApiResult<AiProxyResponse>> = MutableList(6) { index ->
            ApiResult.Success(
                AiProxyResponse("""{"action":"chat","response":"respuesta-$index"}""", null, QuotaSnapshot())
            )
        }
        val api = FakeApi(responses)
        val (ai, _) = service(api, session)

        repeat(6) { index ->
            assertTrue(ai.processCommand("turno-$index").success)
        }

        // Antes del sexto envío hay 5 turnos (10 mensajes) + el actual; el recorte de 3
        // del modo gratuito ya no los elimina cuando hay sesión gestionada.
        val sixthRequest = api.requests[5]
        assertEquals(11, sixthRequest.mensajes.size)
        assertEquals("turno-0", sixthRequest.mensajes.first().texto)
        assertEquals(listOf("user", "model"), sixthRequest.mensajes.take(2).map { it.rol })
    }

    @Test
    fun `managed session makes the service configured without a personal key`() = runBlocking {
        val (ai, _) = service(FakeApi(mutableListOf()), FakeSession())
        assertTrue(ai.isConfigured())
    }

    @Test
    fun `token invalid after refresh marks the link as needing relink`() = runBlocking {
        val session = FakeSession()
        val api = FakeApi(
            mutableListOf(
                ApiResult.Failure(401, "TOKEN_INVALIDO", "caducado"),
                ApiResult.Failure(401, "TOKEN_INVALIDO", "caducado")
            )
        )
        val (ai, _) = service(api, session)

        ai.processCommand("hola")

        assertEquals(true, session.lastNeedsRelink)
    }

    @Test
    fun `quota exhausted does not mark the link as needing relink`() = runBlocking {
        val session = FakeSession()
        val api = FakeApi(
            mutableListOf(
                ApiResult.Failure(429, "CUOTA_AGOTADA", "sin cuota")
            )
        )
        val (ai, _) = service(api, session)

        ai.processCommand("hola")

        assertEquals(false, session.lastNeedsRelink)
    }

}
