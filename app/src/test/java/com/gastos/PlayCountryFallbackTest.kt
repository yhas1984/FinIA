package com.gastos

import com.gastos.domain.model.UserProfileMode
import com.gastos.domain.reform.ReformCountryState
import com.gastos.domain.reform.ReformGate
import com.gastos.feature.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PlayCountryFallbackTest {

    @After
    fun resetGate() {
        ReformGate.setDebugOverride(null, isDebug = true)
        ReformGateAndroid.resetCacheForTest()
    }

    @Test
    fun `billing failure is treated as unknown country`() = runBlocking {
        assertNull(
            PlayCountryProvider.safeLookup<String> { throw IllegalStateException("Billing unavailable") }
        )
    }

    @Test(expected = CancellationException::class)
    fun `cancellation is rethrown`(): Unit = runBlocking {
        PlayCountryProvider.safeLookup<String> { throw CancellationException("cancelled") }
    }

    @Test
    fun `billing success keeps the country`() = runBlocking {
        assertEquals("ES", PlayCountryProvider.safeLookup { "ES" })
    }

    @Test
    fun `fromKnownSettings resolves synchronously for chosen country or debug override`() {
        ReformGateAndroid.resetCacheForTest()
        assertNull(ReformGateAndroid.fromKnownSettings(AppSettings(defaultCountryChosen = false)))

        val chosenFr = ReformGateAndroid.fromKnownSettings(
            AppSettings(defaultCountry = "FR", defaultCountryChosen = true, userProfileMode = UserProfileMode.AUTONOMO)
        )
        assertNotNull(chosenFr)
        assertEquals(ReformCountryState.NO_ES, chosenFr!!.state)

        ReformGate.setDebugOverride(true, isDebug = true)
        val overridden = ReformGateAndroid.fromKnownSettings(
            AppSettings(defaultCountry = "FR", defaultCountryChosen = false, userProfileMode = UserProfileMode.PARTICULAR)
        )
        assertNotNull(overridden)
        assertEquals(ReformCountryState.ES, overridden!!.state)
    }

    @Test
    fun `null Play country is not cached and a later resolve retries`() = runBlocking {
        ReformGateAndroid.resetCacheForTest()
        val settings = AppSettings(userProfileMode = UserProfileMode.PARTICULAR)
        var lookups = 0

        val failed = ReformGateAndroid.resolve(settings) {
            lookups++
            null
        }

        assertEquals(1, lookups)
        assertEquals(ReformCountryState.NO_ES, failed.state)
        // Sin país de Play en caché, la resolución síncrona no puede decidir por Play.
        assertNull(ReformGateAndroid.fromKnownSettings(settings))

        val retried = ReformGateAndroid.resolve(settings) {
            lookups++
            "ES"
        }

        assertEquals(2, lookups)
        assertEquals(ReformCountryState.ES, retried.state)
    }

    @Test
    fun `successful Play country is cached and reused without a second lookup`() = runBlocking {
        ReformGateAndroid.resetCacheForTest()
        val settings = AppSettings(userProfileMode = UserProfileMode.PARTICULAR)
        var lookups = 0

        val resolved = ReformGateAndroid.resolve(settings) {
            lookups++
            "ES"
        }

        assertEquals(ReformCountryState.ES, resolved.state)
        assertEquals(1, lookups)

        val cached = ReformGateAndroid.fromKnownSettings(settings)

        assertNotNull(cached)
        assertEquals(ReformCountryState.ES, cached!!.state)
        assertEquals("ES", cached.playCountry)
        assertEquals(1, lookups)
    }
}
