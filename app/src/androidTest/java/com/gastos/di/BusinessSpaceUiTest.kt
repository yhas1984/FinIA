package com.gastos.di

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.MainActivity
import com.gastos.domain.model.UserProfileMode
import com.gastos.storage.LedgerSlot
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Separate runs on the isolated APK. The real switch restarts Android's application process. */
class BusinessSpaceUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val settings get() = EntryPointAccessors.fromApplication(context, ChatHistoryTestEntryPoint::class.java).settingsRepository()

    private suspend fun checkLedger(business: Boolean, initialize: Boolean) {
        val app = EntryPointAccessors.fromApplication(context, LiveAccountTestEntryPoint::class.java)
        check(!app.sheets().isSignedIn())
        val records = app.snapshots()
        if (initialize) {
            val empty = records.snapshot()
            check(empty.invoices.isEmpty() && empty.incomes.isEmpty() && empty.products.isEmpty() &&
                empty.chatMessages.isEmpty() && empty.commandOperations.isEmpty())
            records.replaceAll(spaceDataset(business))
        }
        checkSpaceDataset(records.snapshot(), business)
    }

    private fun stage(name: String) {
        assumeTrue(context.packageName == "com.gastos.ingresos.uitest.dev")
        assumeTrue(InstrumentationRegistry.getArguments().getString("businessStage") == name)
    }

    private fun shown(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test fun startInVenezuelaWithBusinessFirst() {
        stage("first")
        check(runBlocking { settings.settings.first().userProfileMode } == null)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(20_000) { compose.onAllNodesWithTag("work_option").fetchSemanticsNodes().isNotEmpty() }
            val country = hasText("País o región ·", substring = true) or hasText("Country or region ·", substring = true)
            compose.onNode(country).performScrollTo().performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement("Venez")
            compose.onNodeWithText("Venezuela", substring = true).performClick()
            compose.onNodeWithTag("work_option").performScrollTo().performClick()
            compose.onNodeWithTag("business_name").performScrollTo().performTextReplacement("Mérida")
            compose.onNodeWithTag("personal_option").performScrollTo().performClick()
            compose.onNodeWithTag("business_name").assertDoesNotExist()
            compose.onNodeWithTag("work_option").performScrollTo().performClick()
            compose.onNodeWithTag("start_space").performScrollTo().performClick()
            compose.waitUntil(20_000) { shown("Mérida") && shown(" · VES") }
            compose.onNodeWithTag("space_picker").performClick()
            compose.onNodeWithTag("business_name").performTextReplacement("")
            compose.onNodeWithTag("save_business_name").performScrollTo().performClick()
            compose.waitUntil(10_000) { shown("Negocio") || shown("Business") }
        }
        val s = runBlocking { settings.settings.first() }
        check(s.userProfileMode == UserProfileMode.NEGOCIO && s.defaultCountry == "VE")
        check(s.defaultCurrency == "VES" && s.businessName == null && s.otherSpaceMode == null)
    }

    @Test fun prepareVenezuela() {
        stage("prepare")
        runBlocking {
            check(LedgerSlot.current == LedgerSlot.ORIGINAL)
            check(settings.settings.first().otherSpaceMode == null)
            settings.updateUserProfileMode(UserProfileMode.PARTICULAR)
            settings.updateDefaultCountry("VE")
            settings.updateDefaultCurrency("VES")
            settings.saveBudget("VES", 425.0)
            checkLedger(business = false, initialize = true)
            settings.markOnboardingSeen()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(20_000) { shown("Personal · VES") }
            compose.onNodeWithTag("space_picker").performClick()
            compose.onNodeWithTag("business_name").assertExists()
            compose.onNodeWithTag("switch_space").assertIsEnabled()
        }
    }

    @Test fun renameBusinessAndChangeCurrency() {
        stage("business")
        runBlocking {
            check(LedgerSlot.current == LedgerSlot.SECOND)
            val s = settings.settings.first()
            check(s.userProfileMode == UserProfileMode.NEGOCIO && s.defaultCountry == "VE")
            check(s.defaultCurrency == "VES" && s.budget == null && s.businessName == "Caracas")
            check(settings.fiscalProfile.first { it != "UNKNOWN" } == "GENERIC")
            settings.updateDefaultCurrency("USD")
            settings.saveBudget("USD", 130.0)
            checkLedger(business = true, initialize = true)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(20_000) { shown("Caracas") && shown(" · USD") }
            compose.onNodeWithTag("space_picker").performClick()
            compose.onNodeWithTag("business_name").performTextReplacement("  Café Caracas  ")
            compose.onNodeWithTag("save_business_name").performScrollTo().performClick()
            compose.waitUntil(10_000) { shown("Café Caracas") }
            it.recreate()
            compose.waitUntil(15_000) { shown("Café Caracas") }
        }
        runBlocking {
            val archive = settings.snapshotSettings()
            check(archive.ledgerRole == "NEGOCIO" && archive.businessName == "Café Caracas")
            settings.renameBusiness("")
            check(settings.settings.first().businessName == null)
            settings.restoreSettings(archive)
            check(settings.settings.first().businessName == "Café Caracas")
        }
    }

    @Test fun personalRemainsIndependent() {
        stage("personal")
        runBlocking {
            check(LedgerSlot.current == LedgerSlot.ORIGINAL)
            val s = settings.settings.first()
            check(s.userProfileMode == UserProfileMode.PARTICULAR && s.defaultCountry == "VE")
            check(s.budget == 425.0 && s.defaultCurrency == "VES" && s.businessName == null)
            checkLedger(business = false, initialize = false)
            check(s.otherSpaceMode == UserProfileMode.NEGOCIO && s.otherBusinessName == "Café Caracas")
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(20_000) { shown("Personal · VES") }
            compose.onNodeWithTag("space_picker").performClick()
            compose.onNodeWithText("Café Caracas", substring = true).assertExists()
            compose.onNodeWithTag("business_name").assertDoesNotExist()
        }
    }

    @Test fun businessSurvivesReopening() {
        stage("reopen")
        val s = runBlocking { settings.settings.first() }
        check(s.userProfileMode == UserProfileMode.NEGOCIO && s.defaultCountry == "VE")
        runBlocking { checkLedger(business = true, initialize = false) }
        check(s.budget == 130.0 && s.defaultCurrency == "USD" && s.businessName == "Café Caracas")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(20_000) { shown("Café Caracas") && shown(" · USD") }
        }
    }
}
