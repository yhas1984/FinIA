package com.gastos.feature.chatbot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChatbotWelcomeLayoutTest {

    private val source = File("src/main/java/com/gastos/feature/chatbot/ChatbotScreen.kt").readText()

    @Test
    fun `welcome content is weighted below the api key card instead of overlapping it`() {
        assertTrue(source.contains(".weight(1f)\n                        .fillMaxWidth()\n                        .verticalScroll(rememberScrollState())"))
        assertTrue(source.contains("Modifier.weight(1f).fillMaxWidth().testTag(\"chat_messages\")"))
        assertFalse(source.contains("Box(\n            modifier = Modifier\n                .fillMaxSize()\n                .padding(padding)"))
    }
}
