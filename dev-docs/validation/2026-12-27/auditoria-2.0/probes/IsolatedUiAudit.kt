package com.gastos.di

import android.os.Bundle
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.MainActivity
import com.gastos.R
import com.gastos.common.scan.QuickScanAction
import com.gastos.domain.model.UserProfileMode
import com.gastos.feature.dashboard.DashboardWidget
import com.gastos.repository.DashboardLayout
import com.gastos.widget.WidgetScanContract
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Record observed behavior on a fresh isolated package, without assuming that it is correct. */
class IsolatedUiAudit {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val settings get() = EntryPointAccessors.fromApplication(context, ChatHistoryTestEntryPoint::class.java).settingsRepository()

    private fun report(value: String) {
        instrumentation.sendStatus(2, Bundle().apply { putString("audit",value) })
    }

    @Before fun prepare() {
        check(context.packageName == "com.gastos.ingresos.uitest.dev")
        runBlocking {
            settings.updateUserProfileMode(UserProfileMode.PARTICULAR)
            settings.updateDefaultCountry("MX")
            settings.updateDefaultCurrency("MXN")
            settings.markOnboardingSeen()
            settings.updateDashboardLayout(DashboardLayout(emptyList(),emptySet()))
            check(settings.settings.first().geminiApiKey.isEmpty())
        }
    }

    private fun present(label: String) = compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
    private fun start() = ActivityScenario.launch(MainActivity::class.java).also {
        compose.waitUntil(20_000) { present("Personal · MXN") }
    }

    @Test fun tabs() {
        start().use {
            compose.onNodeWithText(context.getString(R.string.movements_title)).performClick()
            for (id in listOf(R.string.expenses_title, R.string.income_title)) {
                val label = context.getString(id)
                compose.onAllNodesWithText(label).onFirst().performClick()
                compose.onAllNodesWithText(label).onFirst().assertIsSelected()
                val action = if (id == R.string.expenses_title) R.string.new_expense else R.string.new_income
                compose.onNodeWithContentDescription(context.getString(action)).performClick()
                compose.waitUntil(15_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
                check(!present(context.getString(R.string.add_movement_title)))
                compose.onNodeWithContentDescription(context.getString(com.gastos.common.R.string.essential_back)).performClick()
                compose.waitUntil(12_000) { present(label) }
                compose.onAllNodesWithText(label).onFirst().assertIsSelected()
                report("tab=$label editor=true retained=true")
            }
        }
    }

    @Test fun personalization() {
        val changed = DashboardLayout(DashboardWidget.defaultOrder.reversed(),setOf("balance"))
        runBlocking { settings.updateDashboardLayout(changed) }
        start().use {
            compose.waitUntil(15_000) { present("Presupuesto del mes") || present("Monthly budget") }
            val saved = runBlocking { settings.dashboardLayout.first() }
            check("balance" in saved.hiddenWidgets && !present("Balance del mes") && !present("Monthly balance"))
            report("balanceHiddenInSettings=" + ("balance" in saved.hiddenWidgets) + " balanceVisible=" +
                (present("Balance del mes") || present("Monthly balance")) + " firstSaved=" + saved.widgetOrder.first())
        }
    }

    @Test fun budgets() = runBlocking {
        settings.saveBudget("MXN", 500.0)
        settings.saveBudget("USD", 100.0)
        val snapshot = settings.snapshotSettings()
        settings.saveBudget("MXN", 250.0)
        settings.saveBudget("USD", 70.0)
        settings.restoreSettings(snapshot)
        val restored = settings.settings.first().budget
        settings.updateDefaultCurrency("USD")
        check(restored == 500.0 && settings.settings.first().budget == 100.0)
        report("budgetAtBackup=MXN500.0_USD100.0 restoredMXN=$restored restoredUSD=" + settings.settings.first().budget)
    }

    @Test fun widgetAndLanguage() {
        check(android.os.Build.VERSION.SDK_INT >= 33)
        val locales = context.getSystemService(android.app.LocaleManager::class.java)
        val before = locales.applicationLocales
        try {
            start().use {
                compose.onNodeWithTag("space_picker").performClick()
                compose.onNodeWithText("English").performClick()
                compose.waitUntil(20_000) { present("Monthly balance") }
                report("homeInEnglish=" + present("Monthly balance"))
            }
            for (action in listOf(QuickScanAction.CAMERA, QuickScanAction.DOCUMENT)) {
                context.startActivity(WidgetScanContract.intent(context,action))
                compose.waitUntil(16_000) { present("¿Cómo quieres usar la IA?") || present("How would you like to use AI?") }
                check(present("How would you like to use AI?") && !present("¿Cómo quieres usar la IA?"))
                report("widget=$action spanishPrompt=" + present("¿Cómo quieres usar la IA?") +
                    " englishHome=" + present("Monthly balance"))
                Espresso.pressBack()
                compose.waitUntil(12_000) { !present("How would you like to use AI?") }
            }
        } finally {
            locales.applicationLocales = before
        }
    }
}
