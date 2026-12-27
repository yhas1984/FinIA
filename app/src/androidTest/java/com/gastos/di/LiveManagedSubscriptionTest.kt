package com.gastos.di

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.data.account.FinAiApiClientImpl
import com.gastos.data.account.FirebaseAccountAuthRepository
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.feature.settings.BillingCatalog
import com.gastos.repository.AiChatMessage
import com.gastos.repository.AiChatRequest
import com.gastos.repository.AiFile
import com.gastos.repository.AiProxyResponse
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.SubscriptionStatus
import com.gastos.repository.VerifiedSubscription
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Requires a previously confirmed, no-charge Play test subscription. Never starts a purchase. */
@RunWith(AndroidJUnit4::class)
class LiveManagedSubscriptionTest : OptionalDeviceTest() {
    private val report: JSONObject = JSONObject()
    private lateinit var output: File

    @Test
    fun verifyManagedChatAndScanOnIndependentBook(): Unit = runBlocking(Dispatchers.IO) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveManagedSubscription") == "true")
        check(args.getString("playTestConfirmed") == "true" && args.getString("existingOnly") == "true")
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val app: LiveAccountTestEntryPoint = testApp(context)
        val ledger: IndependentLedger = checkNotNull(isolated)
        val baseline = app.snapshots().snapshot()
        output = File(context.filesDir, "qa_independent/managed-subscription.json")
        record("privateWorkbook", true)
        val api: FinAiApiClient = FinAiApiClientImpl(context)
        val session: String = openSession(context, api)
        val before: QuotaSnapshot = readQuota(api, session)
        val afterChat: QuotaSnapshot = checkChat(api, session, before)
        val afterScan: QuotaSnapshot = checkScan(api, session, afterChat)
        check(readQuota(api, session) == afterScan) { "Persisted quota differs from OCR response" }
        ledger.verifyDestination()
        check(baseline == app.snapshots().snapshot()) { "Unexpected ledger mutation" }
        record("passed", true)
    }

    private suspend fun openSession(context: Context, api: FinAiApiClient): String {
        val auth = FirebaseAccountAuthRepository(context)
        val idToken: String = checkNotNull(auth.currentIdToken()) { "Sign into the test account in FinAI Dev" }
        val verified: VerifiedSubscription = api.renewSession(idToken, recover = false).requireSuccess("session")
        api.checkDeviceSlot(idToken).requireSuccess("device")
        record("deviceLinked", true)
        return checkNotNull(verified.sessionToken)
    }

    private suspend fun readQuota(api: FinAiApiClient, session: String): QuotaSnapshot {
        val status: SubscriptionStatus = api.subscriptionStatus(session).requireSuccess("status")
        val plan = checkNotNull(status.subscription)
        check(plan.productId == BillingCatalog.AI_SUBSCRIPTION_PRODUCT_ID)
        check(plan.basePlanId == BillingCatalog.AI_BASE_PLAN_MONTHLY && plan.estado == "ACTIVA")
        val end: Instant = Instant.parse(checkNotNull(plan.finPeriodoPlay))
        val now: Instant = Instant.now()
        check(end.isAfter(now) && end.isBefore(now.plusSeconds(MAX_TEST_SECONDS))) { "Expected accelerated Play renewal" }
        val testExpiry: Long = checkNotNull(status.quota.periodo?.removePrefix("test_")?.toLongOrNull()) {
            "The Worker has not verified a Play test purchase"
        }
        check(status.quota.periodo == "test_$testExpiry" && Instant.ofEpochMilli(testExpiry).epochSecond == end.epochSecond)
        record("playTestVerified", true)
        record("monthlyActive", true)
        record("renewalAt", end.toString())
        record("resetAt", status.quota.fechaReinicio.orEmpty())
        check(plan.finPeriodoPlay == status.quota.fechaReinicio) { "Monthly quota and Play renewal dates differ" }
        return status.quota
    }

    private suspend fun checkChat(api: FinAiApiClient, session: String, before: QuotaSnapshot): QuotaSnapshot {
        val scans: Int = checkNotNull(before.escaneosRestantes)
        val chats: Int = checkNotNull(before.consultasRestantes)
        check(scans in 1..LIMIT && chats in 1..LIMIT)
        record("initialScans", scans)
        record("initialChats", chats)
        val request = AiChatRequest("chat", "ES", "EUR", listOf(
            AiChatMessage("user", "Ejemplo ficticio: sumo 10 EUR y 7 EUR. ¿Qué total resulta? Responde en cifras.")
        ), idempotencyKey = UUID.randomUUID().toString())
        val result: AiProxyResponse = api.chat(session, request).requireSuccess("chat")
        check(result.text.contains("17")) { "Unexpected answer to synthetic sum" }
        check(result.quota == before.copy(consultasRestantes = chats - 1)) { "Incorrect chat quota" }
        record("remainingChats", chats - 1)
        val duplicate = api.chat(session, request)
        check(duplicate is ApiResult.Failure && duplicate.httpStatus == 409 && duplicate.code == "CONFLICTO_IDEMPOTENCIA")
        check(readQuota(api, session) == result.quota) { "Replay consumed quota" }
        record("replayBlocked", true)
        return result.quota
    }

    private suspend fun checkScan(api: FinAiApiClient, session: String, before: QuotaSnapshot): QuotaSnapshot {
        val scans: Int = checkNotNull(before.escaneosRestantes)
        val result: AiProxyResponse = api.ocr(session, makeReceipt(), """{"pais_fiscal":"ES","moneda_defecto":"EUR","tipo_documento":"auto"}""")
            .requireSuccess("ocr")
        check(JSONObject(result.text).getDouble("total") == RECEIPT_TOTAL) { "Incorrect receipt total" }
        check(result.quota == before.copy(escaneosRestantes = scans - 1)) { "Incorrect scan quota" }
        record("printedAmountPreserved", true)
        record("remainingScans", scans - 1)
        return result.quota
    }

    private fun makeReceipt(): AiFile {
        val bitmap: Bitmap = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 42f }
            listOf("TICKET DE PRUEBA - SIN VALIDEZ", "CAFE DEMO", "21/09/2026", "Desayuno  12,50 EUR",
                "TOTAL PAGADO 12,50 EUR").forEachIndexed { index, text ->
                canvas.drawText(text, 50f, 90f + index * 90f, paint)
            }
            val buffer = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer))
            AiFile(buffer.toByteArray(), "synthetic.png", "image/png")
        } finally {
            bitmap.recycle()
        }
    }

    private fun <T> ApiResult<T>.requireSuccess(operation: String): T = when (this) {
        is ApiResult.Success -> value
        is ApiResult.Failure -> error("Managed $operation failed: HTTP $httpStatus, code $code")
    }

    private fun record(key: String, value: Boolean): Unit = writeReport(report.put(key, value))

    private fun record(key: String, value: Int): Unit = writeReport(report.put(key, value))

    private fun record(key: String, value: String): Unit = writeReport(report.put(key, value))

    private fun writeReport(data: JSONObject) {
        output.writeText(data.toString())
    }

    private companion object {
        const val LIMIT: Int = 150
        const val MAX_TEST_SECONDS: Long = 600L
        const val RECEIPT_TOTAL: Double = 12.50
    }
}
