package com.gastos

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayCountryFallbackTest {

    @Test
    fun `billing failure is treated as unknown country`() = runBlocking {
        assertNull(
            PlayCountryProvider.safeLookup<String> { throw IllegalStateException("Billing unavailable") }
        )
    }

    @Test
    fun `billing success keeps the country`() = runBlocking {
        assertEquals("ES", PlayCountryProvider.safeLookup { "ES" })
    }
}
