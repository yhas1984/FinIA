package com.gastos.di

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gastos.MainActivity
import com.gastos.domain.model.ChatMessageRecord
import com.gastos.domain.model.UserProfileMode
import com.gastos.feature.backup.SheetsAuditSession
import com.gastos.feature.chatbot.R
import com.gastos.repository.BackupDataset
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import java.text.NumberFormat
import java.util.Currency
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Start in the isolated app with only the receipts verified by PlaySpendingFixture. */
@RunWith(AndroidJUnit4::class)
class LocalSpendingHomeUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val app by lazy { EntryPointAccessors.fromApplication(context, LiveAccountTestEntryPoint::class.java) }
    private val locale get() = context.resources.configuration.locales[0]
    private val euros by lazy { NumberFormat.getCurrencyInstance(locale).apply { currency = Currency.getInstance("EUR") } }

    @Test fun realHomeAndThreeQuestionsWithoutAi() {
        val id = InstrumentationRegistry.getArguments().getString("playFixtureId")
        assumeTrue(id != null && context.packageName == "com.gastos.ingresos.uitest.dev")
        check(UUID.fromString(id).toString() == id)
        val before: BackupDataset = runBlocking { restoreFixture(requireNotNull(id)) }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(20_000) { compose.onAllNodesWithTag("dashboard_list").fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(10_000) { compose.onAllNodesWithText(euros.format(9.40)).fetchSemanticsNodes().isNotEmpty() }
            capture("dashboard")
            compose.onNodeWithContentDescription(context.getString(com.gastos.R.string.open_ai_assistant)).performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("chat_composer").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(context.getString(R.string.chatbot_local_mode)).assertIsDisplayed()
            check(!app.reader().isConfigured())
            capture("home-chat")
            ask(1, "cuanto he gastado este mes?", 9.40)
            ask(2, "mi gasto de este mes", 9.40)
            ask(3, "cuanto gaste en banana este mes.", 3.35)
            check(!app.reader().isConfigured())
            compose.onNodeWithTag("compare_previous").performScrollTo().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("comparison_result").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("comparison_result").assertTextContains(euros.format(40.0), substring = true)
                .assertTextContains(euros.format(-36.65), substring = true)
            check(!app.reader().isConfigured())
            compose.onNodeWithText("QA B").performScrollTo().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Banana KG").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Banana KG").assertIsDisplayed()
            compose.onNodeWithText("1 kg · " + euros.format(2.20) + "/kg").assertIsDisplayed()
            capture("receipt")
        }
        check(before == runBlocking { app.snapshots().financialSnapshot() })
    }

    private suspend fun restoreFixture(id: String): BackupDataset {
        check(!app.sheets().isSignedIn() && !app.premium().isPremium.value)
        val settings = EntryPointAccessors.fromApplication(context, ChatHistoryTestEntryPoint::class.java).settingsRepository()
        if (settings.settings.first().geminiApiKey == "test-key-for-ui") settings.updateGeminiApiKey("")
        check(settings.settings.first().geminiApiKey.isBlank())
        val archive = SheetsAuditSession(context).archive(app.images(), app.outbox(), app.cache(), app.snapshots(), app.settings())
        val key = File(context.cacheDir, "$id.password")
        val data = File(context.cacheDir, "$id.finai")
        val password = key.readText().toCharArray()
        try {
            data.inputStream().use { archive.restore(it, password) }
        } finally {
            password.fill(' ')
            key.delete()
            data.delete()
        }
        settings.updateUserProfileMode(UserProfileMode.PARTICULAR)
        settings.markOnboardingSeen()
        val snapshot = app.snapshots().financialSnapshot()
        check(snapshot.invoices.size == 3 && snapshot.products.size == 5 && snapshot.incomes.isEmpty())
        check(app.snapshots().snapshot().chatMessages.isEmpty())
        return snapshot
    }

    private fun ask(index: Int, question: String, expected: Double) {
        compose.onNode(hasSetTextAction()).performTextReplacement(question)
        compose.onNodeWithContentDescription(context.getString(R.string.chatbot_cd_send)).performClick()
        val messages = runBlocking {
            withTimeout(15_000) {
                var history: List<ChatMessageRecord>
                do {
                    kotlinx.coroutines.delay(100)
                    history = app.snapshots().snapshot().chatMessages
                } while (history.size < index * 2)
                history
            }
        }
        check(messages.size == index * 2 && messages[messages.lastIndex - 1].visibleText == question)
        val answer = messages.last()
        check(answer.role == "model" && !answer.includeInContext)
        check(context.getString(R.string.chatbot_report_total_line, euros.format(expected)) in answer.visibleText)
        if (index == 3) checkBanana(answer.visibleText)
        Espresso.closeSoftKeyboard()
        compose.waitForIdle()
        compose.onNodeWithTag("chat_messages").performScrollToIndex(index * 2 - 2)
        compose.onNodeWithText(question).assertIsDisplayed()
        if (index == 3) {
            compose.onNodeWithTag("receipt_report").assertIsDisplayed()
            compose.onAllNodesWithText(euros.format(expected)).onLast().assertIsDisplayed()
            compose.onNodeWithText(NumberFormat.getNumberInstance(locale).format(1.58) + " kg", substring = true).assertExists()
        } else compose.onAllNodesWithText(answer.visibleText).onLast().assertIsDisplayed()
        capture("answer-$index")
    }

    private fun checkBanana(text: String) {
        val numbers = NumberFormat.getNumberInstance(locale)
        check(context.getString(R.string.chatbot_report_matches, 2, 2) in text)
        check(context.getString(R.string.chatbot_report_units_line, numbers.format(1.58) + " kg") in text)
        check("BANANA: " + numbers.format(0.58) + " kg · " + euros.format(1.15) in text)
        check("Banana KG: 1 kg · " + euros.format(2.20) in text)
        check("Batido" !in text && euros.format(40.0) !in text)
    }

    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(context.filesDir, "$name.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
