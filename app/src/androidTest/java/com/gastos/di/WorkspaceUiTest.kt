package com.gastos.di

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.MainActivity
import com.gastos.domain.model.UserProfileMode
import com.gastos.repository.DashboardLayout
import com.gastos.storage.LedgerSlot
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class WorkspaceUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val settings get() = EntryPointAccessors.fromApplication(context, ChatHistoryTestEntryPoint::class.java).settingsRepository()
    private fun isolated() = assumeTrue(context.packageName == "com.gastos.ingresos.uitest.dev")

    @Test fun mexicoOffersBusinessWithoutSpanishTaxesAndKeepsItsOwnCurrency() {
        isolated()
        val previous = runBlocking { settings.settings.first() }
        try {
            runBlocking {
                settings.updateUserProfileMode(UserProfileMode.PARTICULAR)
                settings.updateDefaultCountry("MX")
                settings.updateDefaultCurrency("MXN")
                settings.markOnboardingSeen()
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.waitUntil(20_000) { compose.onAllNodesWithText("Personal · MXN").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("space_picker").performClick()
                compose.onNodeWithText("English").assertIsDisplayed()
                compose.onNodeWithText("Español").assertIsDisplayed()
                compose.onNodeWithTag("switch_space").assertIsDisplayed()
                compose.onNodeWithText("Abrir Autónomo · España").assertDoesNotExist()
                compose.onNodeWithText("Open Self-employed · Spain").assertDoesNotExist()
            }
        } finally {
            runBlocking {
                settings.updateDefaultCountry(previous.defaultCountry)
                settings.updateDefaultCurrency(previous.defaultCurrency)
                settings.updateUserProfileMode(previous.userProfileMode ?: UserProfileMode.PARTICULAR)
            }
        }
    }

    @Test fun englishPersonalInMexicoCanSelectAnotherRegion() {
        isolated()
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val languages = context.getSystemService(android.app.LocaleManager::class.java)
        val before = languages.applicationLocales
        val previous = runBlocking { settings.settings.first() }
        val previousLayout = runBlocking { settings.dashboardLayout.first() }
        try {
            runBlocking {
                // This case asserts the translated balance. It may have been hidden by the user.
                settings.updateDashboardLayout(DashboardLayout(emptyList(), emptySet()))
                settings.updateUserProfileMode(UserProfileMode.PARTICULAR)
                settings.updateDefaultCountry("MX")
                settings.updateDefaultCurrency("MXN")
                settings.markOnboardingSeen()
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.waitUntil(20_000) { compose.onAllNodesWithTag("space_picker").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("space_picker").performClick()
                compose.onNodeWithText("English").performClick()
                compose.waitUntil(20_000) { compose.onAllNodesWithText("Monthly balance").fetchSemanticsNodes().isNotEmpty() }
                if (compose.onAllNodesWithText("Close").fetchSemanticsNodes().isNotEmpty())
                    compose.onNodeWithText("Close").performClick()
                compose.onNodeWithText("Personal · MXN").assertIsDisplayed()
                compose.onNodeWithText("Expenses").assertIsDisplayed()
                val image = compose.onRoot().captureToImage().asAndroidBitmap()
                java.io.File(context.filesDir, "mexico.png").outputStream().use { out ->
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, out))
                }
                compose.onNodeWithTag("space_picker").performClick()
                compose.onNodeWithTag("switch_space").assertIsDisplayed()
                compose.onNodeWithText("Abrir Autónomo · España").assertDoesNotExist()
                compose.onNodeWithText("Open Self-employed · Spain").assertDoesNotExist()
                if (previous.otherSpaceMode == null) {
                    compose.onNodeWithText("Open Business").assertIsDisplayed()
                    compose.onNodeWithTag("business_name").assertExists()
                }
                compose.onNodeWithText("Region, currency and appearance").performClick()
                compose.onNodeWithText("Mexico").performScrollTo().performClick()
                compose.onNodeWithText("France").performScrollTo().performClick()
                compose.waitUntil(8_000) { runBlocking { settings.settings.first().defaultCountry } == "FR" }
                check(runBlocking { settings.settings.first().defaultCurrency } == "MXN")
                compose.onNodeWithText("Your tax profile").assertDoesNotExist()
            }
        } finally {
            languages.applicationLocales = before
            runBlocking {
                settings.updateDashboardLayout(previousLayout)
                settings.updateDefaultCountry(previous.defaultCountry)
                settings.updateDefaultCurrency(previous.defaultCurrency)
                settings.updateUserProfileMode(previous.userProfileMode ?: UserProfileMode.PARTICULAR)
            }
        }
    }

    @Test fun spainOffersAutonomoWithoutBusinessName() {
        isolated()
        val previous = runBlocking { settings.settings.first() }
        assumeTrue(previous.otherSpaceMode == null)
        try {
            runBlocking {
                settings.updateUserProfileMode(UserProfileMode.PARTICULAR)
                settings.updateDefaultCountry("ES")
                settings.markOnboardingSeen()
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.waitUntil(20_000) { compose.onAllNodesWithTag("space_picker").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("space_picker").performClick()
                compose.onNodeWithTag("switch_space").assertIsDisplayed()
                compose.onNodeWithTag("business_name").assertDoesNotExist()
                val english = context.resources.configuration.locales[0].language == "en"
                compose.onNodeWithText(if (english) "Open Self-employed · Spain" else "Abrir Autónomo · España").assertExists()
            }
        } finally {
            runBlocking {
                settings.updateDefaultCountry(previous.defaultCountry)
                settings.updateUserProfileMode(previous.userProfileMode ?: UserProfileMode.PARTICULAR)
            }
        }
    }

    @Test fun separateLedgerCannotReuseLegacyBookOrBackupFiles() {
        isolated()
        check(LedgerSlot.ORIGINAL.acceptsRemote(null))
        check(!LedgerSlot.SECOND.acceptsRemote(null))
        for (space in LedgerSlot.entries) {
            check(space.acceptsRemote(space.name) && !space.acceptsRemote(space.other.name))
            listOf("gastos_ingresos_db", "finai_remote_sync.db", "invoice_images", "document_drafts",
                "finai_sheets_sync", "finai_backup_keys", "backup_restore_journal.json").forEach {
                check(space.nameFor(it) != space.other.nameFor(it))
            }
        }
    }

    @Test fun verifiedSpaceAfterReopen() {
        isolated()
        val expected = InstrumentationRegistry.getArguments().getString("expectedSpace")
        assumeTrue(expected in listOf("ORIGINAL", "SECOND"))
        check(LedgerSlot.current.name == expected)
        val app = EntryPointAccessors.fromApplication(context, LiveAccountTestEntryPoint::class.java)
        val data = runBlocking { app.snapshots().snapshot() }
        val mode = runBlocking { settings.settings.first().userProfileMode }
        if (expected == "SECOND") {
            check(mode == UserProfileMode.AUTONOMO)
            check(data.invoices.isEmpty() && data.incomes.isEmpty() && data.products.isEmpty() && data.chatMessages.isEmpty())
            check(!app.sheets().isSignedIn())
        } else {
            check(mode == UserProfileMode.PARTICULAR)
            check(data.invoices.size == 3 && data.products.size == 5 && data.chatMessages.size >= 6)
        }
    }
}
