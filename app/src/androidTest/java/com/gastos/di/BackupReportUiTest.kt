package com.gastos.di

import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.ContextThemeWrapper
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.MainActivity
import com.gastos.feature.backup.BackupScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class BackupReportUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun spanishReportActionsAreGroupedAndVisible() = check("es")
    @Test fun englishReportActionsAreGroupedAndVisible() = check("en")
    private fun check(language: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val localized = ContextThemeWrapper(activity, activity.theme).apply {
                    applyOverrideConfiguration(Configuration().apply { setLocale(Locale.forLanguageTag(language)) })
                }
                activity.setContent {
                    CompositionLocalProvider(
                        LocalContext provides localized,
                        LocalConfiguration provides localized.resources.configuration,
                        LocalResources provides localized.resources
                    ) {
                        MaterialTheme { BackupScreen(onNavigateBack = {}, page = com.gastos.feature.backup.DataPage.REPORTS) }
                    }
                }
            }
            val export = if (language == "es") "Exportar informe" else "Export report"
            compose.onNodeWithText(export).performScrollTo().assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            // Window animations are outside Compose's test clock on Android 8.
            android.os.SystemClock.sleep(500)
            compose.onAllNodes(hasText("CSV", substring = true) and hasAnyAncestor(isDialog())).onFirst().assertIsDisplayed()
            compose.onNodeWithText("PDF").assertIsDisplayed()
            compose.onNodeWithText(if (language == "es") "Guardar" else "Save").assertIsDisplayed()
            compose.onNodeWithText(if (language == "es") "Compartir" else "Share").assertIsDisplayed()
            compose.onAllNodes(isDialog()).assertCountEquals(1)
            val bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            File(context.filesDir,"report-dialog-$language.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
    }
}
