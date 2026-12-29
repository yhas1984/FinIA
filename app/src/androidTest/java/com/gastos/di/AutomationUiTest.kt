package com.gastos.di

import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.ContextThemeWrapper
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.MainActivity
import com.gastos.automation.AutomationScreen
import com.gastos.automation.WalletCaptureControls
import com.gastos.automation.CategoriesSection
import com.gastos.automation.OrganizationEditorSheet
import com.gastos.automation.OrganizationDraft
import com.gastos.automation.OrganizationEditor
import com.gastos.common.SaveState
import com.gastos.domain.model.Category
import com.gastos.domain.model.DocumentKind
import com.gastos.R
import com.gastos.domain.model.UserProfileMode
import com.gastos.feature.settings.R as SettingsR
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/** Reads the catalog and exercises drafts without creating records or granting permissions. */
@RunWith(AndroidJUnit4::class)
class AutomationUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val localizedContext: android.content.Context by lazy {
        val config = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("es"))
            setLocales(android.os.LocaleList(Locale.forLanguageTag("es")))
        }
        context.createConfigurationContext(config)
    }
    private fun settingsTab() = navigationTab(text(com.gastos.R.string.settings_title))
    private fun text(id: Int, vararg args: Any) = localizedContext.getString(id, *args)
    private fun waitForSettings() {
        compose.waitUntil(20_000) {
            compose.onAllNodes(settingsTab()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @get:org.junit.Rule val fiscalEnvironment = FiscalUiEnvironment()

    @Before
    fun seedProfile() {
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

    @Test fun spanishTabsAndWalletConsentAreReadable() = check("es")
    @Test fun englishTabsAndWalletConsentAreReadable() = check("en")
    @Test fun darkThemeAndLargeEnglishTextRemainUsable() = check("en", dark = true, fontScale = 1.5f)

    @Test fun categoryFiltersAreIndependentFromRulesAndSurviveReturningAndRecreation() {
        ActivityScenario.launch<MainActivity>(
            android.content.Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_FORCE_REFORM, true)
        ).use { scenario ->
            waitForSettings()
            compose.onNode(settingsTab()).performClick()
            compose.onNodeWithText(text(com.gastos.common.R.string.essential_organization)).performClick()
            compose.onNodeWithTag("section-CATEGORIES").performClick()
            compose.onNodeWithText(text(R.string.income_title)).performClick().assertIsSelected()
            compose.onNodeWithTag("section-RULES").performScrollTo().performClick()
            compose.onNodeWithText(text(R.string.expenses_title)).assertIsSelected()
            compose.onNodeWithTag("section-CATEGORIES").performScrollTo().performClick()
            compose.onNodeWithText(text(R.string.income_title)).assertIsSelected()
            scenario.recreate()
            compose.onNodeWithText(text(R.string.income_title)).assertIsSelected()
        }
    }

    @Test fun onlyOneCategoryExpandsAndChildEditorKeepsItsParentWithLongLabels() {
        val parent = Category("long-parent", DocumentKind.EXPENSE, "Vehículo profesional y desplazamientos del equipo de reparto")
        val second = Category("second-parent", DocumentKind.EXPENSE, "Otro vehículo")
        val child = Category("child", DocumentKind.EXPENSE, "Combustible y mantenimiento en desplazamientos", parent.id)
        val archived = Category("archived", DocumentKind.EXPENSE, "Archivada de prueba", archived = true)
        val rows = listOf(parent, second, child, archived)
        val expanded = mutableStateOf("")
        val showArchived = mutableStateOf(false)
        val draft = mutableStateOf<OrganizationDraft?>(null)
        var restoredId = ""
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(activity.resources.displayMetrics.density, 1.5f)) {
                    MaterialTheme { androidx.compose.foundation.layout.Column {
                        CategoriesSection(rows, DocumentKind.EXPENSE, {}, expanded.value, { expanded.value = it },
                            showArchived.value, { showArchived.value = it }, false,
                            onCreate = { draft.value = OrganizationDraft(OrganizationEditor.CATEGORY, parentId = it) },
                            onRename = {}, onArchive = { restoredId = it.id })
                        draft.value?.let { editor -> OrganizationEditorSheet(editor, rows, SaveState.Idle,
                            editor.name.isNotEmpty(), { draft.value = it }, { draft.value = null }, {}) }
                    } }
                }
            } }
            compose.onNodeWithTag("category-${parent.id}").performClick()
            compose.onNodeWithText(child.name).assertIsDisplayed()
            compose.onNodeWithTag("category-${second.id}").performClick()
            compose.onNodeWithText(child.name).assertDoesNotExist()
            compose.onNodeWithText(text(R.string.show_archived)).performClick()
            compose.onNodeWithContentDescription(text(R.string.organization_options, archived.name)).performClick()
            compose.onNodeWithText(text(R.string.unarchive_category)).performClick()
            compose.runOnIdle { org.junit.Assert.assertEquals(archived.id, restoredId) }
            compose.onNodeWithTag("category-${parent.id}").performClick()
            compose.onNodeWithText(text(R.string.add_subcategory)).performClick()
            compose.runOnIdle { org.junit.Assert.assertEquals(parent.id, draft.value?.parentId) }
            compose.onNodeWithText(text(R.string.subcategory_parent, parent.name)).assertIsDisplayed()
            compose.onNodeWithTag("editor-name").performTextInput("Reparaciones y mantenimiento preventivo")
            screenshot("organization-child-editor-large.png")
        }
    }

    private fun respondToDiscardDialog(action: Int) {
        val title = compose.onNodeWithText(text(R.string.discard_title))
        val keep = compose.onNodeWithText(text(R.string.continue_editing))
        val discard = compose.onNodeWithText(text(R.string.discard_changes))
        compose.onNodeWithContentDescription(text(R.string.automation_dismiss))
            .performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        // The confirmation is a separate Android window. Its first layout can follow the sheet's click.
        compose.waitUntil(5_000) { title.isDisplayed() && keep.isDisplayed() && discard.isDisplayed() }
        title.assertIsDisplayed().assert(hasAnyAncestor(isDialog()))
        keep.assertIsEnabled()
        discard.assertIsEnabled()
        compose.onNodeWithText(text(action)).performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text(R.string.discard_title)).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun dirtyEditorKeepsFieldsAfterErrorsDismissalAndActivityRecreation() {
        ActivityScenario.launch<MainActivity>(
            android.content.Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_FORCE_REFORM, true)
        ).use { scenario ->
            waitForSettings()
            compose.onNode(settingsTab()).performClick()
            compose.onNodeWithText(text(com.gastos.common.R.string.essential_organization)).performClick()
            compose.onNodeWithTag("section-CATEGORIES").performClick()
            compose.onNodeWithText(text(R.string.new_category)).performClick()
            compose.onNodeWithTag("editor-name").performTextInput(" ")
            compose.onNodeWithTag("editor-save").performScrollTo().performClick()
            compose.onNodeWithTag("editor-error").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("editor-name").performScrollTo().performTextReplacement("Unsaved QA category")
            respondToDiscardDialog(R.string.continue_editing)
            compose.onNodeWithTag("editor-name").assertTextContains("Unsaved QA category")
            scenario.recreate()
            compose.waitUntil(5_000) { compose.onNodeWithTag("editor-name").isDisplayed() }
            compose.onNodeWithTag("editor-name").assertTextContains("Unsaved QA category")
            respondToDiscardDialog(R.string.discard_changes)
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("organization-editor").fetchSemanticsNodes().isEmpty() &&
                    compose.onNodeWithText(text(R.string.new_category)).isDisplayed()
            }
            compose.onNodeWithTag("organization-editor").assertDoesNotExist()
            compose.onNodeWithText(text(R.string.new_category)).assertIsDisplayed()
        }
    }

    @Test fun settingsOpensWalletDirectlyAndRetainsItAfterRecreation() {
        ActivityScenario.launch<MainActivity>(
            android.content.Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_FORCE_REFORM, true)
        ).use { scenario ->
            waitForSettings()
            compose.onNode(settingsTab()).performClick()
            compose.onNodeWithText(text(SettingsR.string.wallet_settings)).assertIsDisplayed().performClick()
            compose.onNodeWithText(text(R.string.wallet_enable)).assertIsDisplayed().assertHasClickAction()
            scenario.recreate()
            compose.onNodeWithText(text(R.string.wallet_enable)).assertIsDisplayed()
            val bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            File(context.filesDir, "wallet-direct-settings.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test fun enabledCaptureWithoutAndroidPermissionCanBeSwitchedOff() {
        val enabled = mutableStateOf(true)
        var accessRequested = false
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent { MaterialTheme {
                WalletCaptureControls(enabled.value, false, { enabled.value = it }, { accessRequested = true })
            } } }
            val control = compose.onNodeWithText(text(R.string.wallet_enable))
            control.assertIsOn()
            compose.onNodeWithText(text(R.string.wallet_access_needed)).assertIsDisplayed()
            compose.onNodeWithText(text(R.string.wallet_notification_access)).performClick()
            compose.runOnIdle { org.junit.Assert.assertTrue(accessRequested) }
            control.performClick().assertIsOff()
            compose.onNodeWithText(text(R.string.wallet_disabled)).assertIsDisplayed()
            // Android access and stored activation are independent, so the permission action remains available.
            compose.onNodeWithText(text(R.string.wallet_notification_access)).assertIsDisplayed()
        }
    }

    @Test fun androidPermissionAloneDoesNotEnableCapture() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent { MaterialTheme {
                WalletCaptureControls(false, true, {}, {})
            } } }
            compose.onNodeWithText(text(R.string.wallet_enable)).assertIsOff()
            compose.onNodeWithText(text(R.string.wallet_disabled)).assertIsDisplayed()
            compose.onNodeWithText(text(R.string.wallet_active)).assertDoesNotExist()
        }
    }

    @Test fun permissionRevocationKeepsActivationVisibleAndAllowsImmediateDisable() {
        val enabled = mutableStateOf(true)
        val access = mutableStateOf(true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent { MaterialTheme {
                WalletCaptureControls(enabled.value, access.value, { enabled.value = it }, {})
            } } }
            compose.onNodeWithText(text(R.string.wallet_active)).assertIsDisplayed()
            compose.runOnIdle { access.value = false }
            compose.onNodeWithText(text(R.string.wallet_enable)).assertIsOn()
            compose.onNodeWithText(text(R.string.wallet_access_needed)).assertIsDisplayed()
            compose.onNodeWithText(text(R.string.wallet_enable)).performClick().assertIsOff()
        }
    }

    private fun check(language: String, dark: Boolean = false, fontScale: Float = 1f) {
        lateinit var localized: android.content.Context
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                // Scope the language to this composition; do not mutate resources
                // shared with later activities or notification services.
                localized = ContextThemeWrapper(activity, activity.theme).apply {
                    applyOverrideConfiguration(Configuration().apply { setLocale(Locale.forLanguageTag(language)) })
                }
                activity.setContent {
                    CompositionLocalProvider(
                        LocalContext provides localized,
                        LocalConfiguration provides localized.resources.configuration,
                        LocalDensity provides Density(activity.resources.displayMetrics.density, fontScale)
                    ) { MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) { AutomationScreen(onBack = {}) } }
                }
            }
            val collapsed = if (language == "es") "Plegada" else "Collapsed"
            val expanded = if (language == "es") "Desplegada" else "Expanded"
            listOf("CATEGORIES", "RULES", "LIMITS", "WALLET").forEach { section ->
                compose.onNodeWithTag("section-$section").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsed))
            }
            screenshot("organization-collapsed-$language${if (dark) "-dark-large" else ""}.png")
            compose.onNodeWithTag("section-RULES").performScrollTo().performClick()
            compose.onNodeWithText(if (language == "es") "Nueva regla" else "New rule").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("section-RULES").performScrollTo().performClick()
            compose.onNodeWithText(if (language == "es") "Nueva regla" else "New rule").assertDoesNotExist()
            compose.onNodeWithTag("section-LIMITS").performScrollTo().performClick()
            compose.onNodeWithText(if (language == "es") "Nuevo límite" else "New limit").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("section-WALLET").performScrollTo().performClick()
            compose.onNodeWithTag("section-LIMITS").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsed))
            compose.onNodeWithTag("section-WALLET").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expanded))
            compose.onNodeWithText(localized.getString(R.string.wallet_enable)).performScrollTo().assertIsDisplayed()
            screenshot("organization-wallet-$language${if (dark) "-dark-large" else ""}.png")
            val bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            File(context.filesDir, "automation-wallet-$language.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    private fun screenshot(name: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        File(context.filesDir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
