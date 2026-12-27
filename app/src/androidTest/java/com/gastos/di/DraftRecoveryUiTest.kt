package com.gastos.di

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.MainActivity
import com.gastos.domain.model.*
import com.gastos.feature.chatbot.ChatbotScreen
import com.gastos.feature.chatbot.DocumentCaptureViewModel
import com.gastos.storage.CaptureStart
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Reopen previously extracted test drafts, without sending photos to an external OCR service. */
@RunWith(AndroidJUnit4::class)
class DraftRecoveryUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun invoiceWithDiscount() = recover(ScannedDocument(
        kind = "factura_recibida", date = "2026-09-07", issuer = "Proveedor QA", currency = "EUR",
        total = 649.99, taxBase = 537.18, vatAmount = 112.81, vatPercent = 21.0,
        taxes = listOf(DocumentTax("IVA", 21.0, 537.18, 112.81, TaxTreatment.TAXABLE)), taxesComplete = true,
        linesComplete = true, lines = listOf(ScannedLine("Material QA", 1.0, 991.73, 991.73, 21.0),
            ScannedLine("Descuento total", 1.0, -454.55, -454.55, 21.0))
    ))

    @Test fun payrollWithDeductions() = recover(ScannedDocument(
        kind = "nomina", issuer = "Empresa QA", currency = "EUR", gross = 990.0, net = 890.0,
        payPeriod = "1–31 January 2026", payroll = PayrollDetails(periodStart = "2026-01-01",
            periodEnd = "2026-01-31", totalDeductions = 100.0, linesComplete = true,
            lines = listOf(PayrollLine("Salario", PayrollLineType.EARNING, 990.0),
                PayrollLine("Cotización", PayrollLineType.DEDUCTION, 100.0,
                    deductionType = PayrollDeductionType.SOCIAL_SECURITY)))
    ))

    private fun recover(document: ScannedDocument): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName == "com.gastos.ingresos.uitest.dev")
        val app = EntryPointAccessors.fromApplication(context, LiveAccountTestEntryPoint::class.java)
        val store = app.captureStore()
        val source = File.createTempFile("draft-qa-", ".png", context.cacheDir)
        try {
            val image = Bitmap.createBitmap(640, 80, Bitmap.Config.ARGB_8888)
            Canvas(image).apply {
                drawColor(android.graphics.Color.WHITE)
                drawText("${document.issuer} ${source.name}", 10f, 50f, Paint().apply { textSize = 22f })
            }
            source.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
            val draft = (store.start(Uri.fromFile(source)) as CaptureStart.Draft).value
            val uuid = draft.uuid
            val normalized = DocumentValidator.validate(document)
            assertTrue(normalized.issues.toString(), normalized.issues.isEmpty())
            store.update(uuid, DocumentEvidence(normalized.document, sourceSha256 = draft.sourceSha256,
                originalExtraction = "QA"))
            val pending = checkNotNull(store.get(uuid))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var capture: DocumentCaptureViewModel
                scenario.onActivity { activity ->
                    capture = ViewModelProvider(activity)[DocumentCaptureViewModel::class.java]
                    activity.setContent { MaterialTheme { ChatbotScreen(captureModel = capture) } }
                    capture.open(pending)
                }
                withTimeout(20_000) { while (capture.state.value.busy) delay(50) }
                assertEquals(uuid, capture.state.value.saved?.uuid)
                assertNull(store.get(uuid))
                val snapshot = app.snapshots().snapshot()
                assertEquals(1, snapshot.chatMessages.count { it.documentUuid == uuid })
                val uri = if (document.kind == "nomina") {
                    val saved = snapshot.incomes.single { it.documentUuid == uuid }
                    assertEquals(890.0, saved.monto, 0.001)
                    assertEquals(PayrollDateBasis.PERIOD_END, saved.evidence!!.document.payroll!!.dateBasis)
                    saved.imagenUri
                } else {
                    val saved = snapshot.invoices.single { it.documentUuid == uuid }
                    assertEquals(649.99, saved.total, 0.001)
                    assertEquals(454.55, saved.evidence!!.document.discount!!, 0.001)
                    assertEquals(991.73, snapshot.products.single { it.invoiceId == saved.id }.precioUnitario, 0.001)
                    saved.imagenUri
                }
                val duplicate = store.start(Uri.parse(uri)) as CaptureStart.Duplicate
                assertEquals(uuid, duplicate.records.single().uuid)
                compose.onNodeWithTag("chat_composer").assertIsDisplayed()
            }
        } finally {
            source.delete()
        }
    }
}
