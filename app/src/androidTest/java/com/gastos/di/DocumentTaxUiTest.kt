package com.gastos.di

import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.ContextThemeWrapper
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.MainActivity
import com.gastos.data.local.entity.toEntity
import com.gastos.domain.model.*
import com.gastos.feature.invoices.EditInvoiceScreen
import com.gastos.feature.incomes.EditIncomeScreen
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class DocumentTaxUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:org.junit.Rule val fiscalEnvironment = FiscalUiEnvironment()

    @Before
    fun seedProfile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assume.assumeTrue("Use -PisolatedUiTests=true", context.packageName == "com.gastos.ingresos.uitest.dev")
        runBlocking {
            EntryPointAccessors.fromApplication(context, ChatHistoryTestEntryPoint::class.java)
                .settingsRepository()
                .apply {
                    updateUserProfileMode(UserProfileMode.AUTONOMO)
                    markOnboardingSeen()
                }
        }
    }

    @Test fun expenseMixedTaxesSpanish() = verifyEditor("es", false)
    @Test fun incomeSharedTaxesEnglish() = verifyEditor("en", true)

    private fun verifyEditor(language: String, isIncome: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val database = AppModule.provideDatabase(context)
        val taxes = if (isIncome) listOf(DocumentTax("GST", 5.0, 100.0, 5.0, TaxTreatment.TAXABLE), DocumentTax("PST", 7.0, 100.0, 7.0, TaxTreatment.TAXABLE))
            else listOf(DocumentTax("IVA", 21.0, 100.0, 21.0, TaxTreatment.TAXABLE), DocumentTax("IVA", 10.0, 50.0, 5.0, TaxTreatment.TAXABLE), DocumentTax("IVA", 4.0, 25.0, 1.0, TaxTreatment.TAXABLE))
        val invoice = Invoice(documentUuid = "synthetic-tax-ui-$language", fecha = DocumentValidator.parseDate("2026-09-20")!!,
            proveedor = "SYNTHETIC TAX DOCUMENT", tipo = InvoiceType.GASTO, total = if (isIncome) 112.0 else 202.0,
            baseImponible = if (isIncome) 100.0 else 175.0, cuotaIva = if (isIncome) 12.0 else 27.0,
            moneda = if (isIncome) "CAD" else "EUR", ivaPercent = null, taxes = taxes)
        val id = runBlocking {
            if (isIncome) database.incomeDao().insertIncomeEntity(invoice.toIncome().toEntity()) else database.invoiceDao().insertInvoice(invoice.toEntity())
        }
        try {
            lateinit var localized: android.content.Context
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    localized = ContextThemeWrapper(activity, activity.theme).apply {
                        applyOverrideConfiguration(Configuration().apply { setLocale(Locale.forLanguageTag(language)) })
                    }
                    activity.setContent {
                        CompositionLocalProvider(
                            LocalContext provides localized,
                            LocalConfiguration provides localized.resources.configuration
                        ) {
                            MaterialTheme {
                                if (isIncome) EditIncomeScreen(id, {}) else EditInvoiceScreen(id, {})
                            }
                        }
                    }
                }
                val title = localized.getString(com.gastos.common.R.string.essential_taxes)
                compose.waitUntil(15_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
                compose.onNodeWithText(title).performClick()
                val name = if (isIncome) "GST" else "IVA"
                compose.onAllNodesWithText(name).onFirst().performScrollTo().assertIsDisplayed()
                compose.onNodeWithText(if (language == "es") "Revisar documento" else "Review document").assertDoesNotExist()
                compose.onAllNodesWithText(if (language == "es") "IVA %" else "VAT %").assertCountEquals(0)
                compose.onAllNodesWithText(if (language == "es") "Quitar impuesto" else "Remove tax").onFirst().performScrollTo().assertIsDisplayed()
                compose.onAllNodesWithText(if (isIncome) "5" else "21").onFirst().assertIsDisplayed()
                compose.waitForIdle()
                instrumentation.uiAutomation.waitForIdle(500, 5_000)
                val screenshot = instrumentation.uiAutomation.takeScreenshot()
                File(context.getExternalFilesDir(null), "tax-editor-$language.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                screenshot.recycle()
            }
        } finally {
            runBlocking {
                if (isIncome) database.incomeDao().deleteByIdentity(id, invoice.documentUuid)
                else database.invoiceDao().deleteByIdentity(id, invoice.documentUuid)
            }
            database.close()
        }
    }
}
