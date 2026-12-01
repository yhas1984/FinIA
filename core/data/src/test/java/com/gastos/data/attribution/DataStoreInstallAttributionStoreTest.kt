package com.gastos.data.attribution

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.gastos.domain.attribution.FinKitCampaign
import com.gastos.domain.attribution.InstallAttribution
import com.gastos.domain.attribution.InstallReferrerGateway
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataStoreInstallAttributionStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `captures install referrer only once even across repeated calls`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tmp.newFolder(), "attribution.preferences_pb") }
        )
        val store = DataStoreInstallAttributionStore(dataStore)
        var gatewayCalls = 0
        val gateway = object : InstallReferrerGateway {
            override suspend fun fetchOnce(timeoutMs: Long): InstallAttribution {
                gatewayCalls++
                return InstallAttribution(
                    source = "x",
                    medium = "finkit_web",
                    campaign = FinKitCampaign.CUOTA_AUTONOMOS,
                    content = "iva__result_android",
                    clickTimestampSeconds = 100L,
                    installBeginTimestampSeconds = 200L,
                    isFromFinKitEcosystem = true,
                    origin = "x"
                )
            }
        }

        val first = store.captureOnceIfNeeded(gateway)
        val second = store.captureOnceIfNeeded(gateway)

        assertEquals(1, gatewayCalls)
        assertNotNull(first)
        assertEquals(first, second)
        assertEquals("x", first?.origin)
        assertEquals(FinKitCampaign.CUOTA_AUTONOMOS, store.attribution.first()?.campaign)
        assertEquals("iva__result_android", store.attribution.first()?.content)
        assertEquals("x", store.attribution.first()?.origin)
    }

    @Test
    fun `retries after a transient null and persists attribution on the next boot`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tmp.newFolder(), "attribution_retry.preferences_pb") }
        )
        val store = DataStoreInstallAttributionStore(dataStore)
        var gatewayCalls = 0
        val gateway = object : InstallReferrerGateway {
            override suspend fun fetchOnce(timeoutMs: Long): InstallAttribution? {
                gatewayCalls++
                if (gatewayCalls == 1) return null
                return InstallAttribution(
                    source = "finkit",
                    medium = "finkit_web",
                    campaign = FinKitCampaign.CUOTA_AUTONOMOS,
                    content = "iva__result_android",
                    clickTimestampSeconds = 100L,
                    installBeginTimestampSeconds = 200L,
                    isFromFinKitEcosystem = true,
                    origin = "x"
                )
            }
        }

        // Primer arranque: Play Install Referrer no responde (null/timeout).
        assertNull(store.captureOnceIfNeeded(gateway))
        // Segundo arranque: debe reintentar, no dar la instalación por cerrada.
        val retried = store.captureOnceIfNeeded(gateway)

        assertEquals(2, gatewayCalls)
        assertNotNull(retried)
        assertEquals(FinKitCampaign.CUOTA_AUTONOMOS, store.attribution.first()?.campaign)
    }

    @Test
    fun `stops retrying after the bounded attempts without a definitive answer`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tmp.newFolder(), "attribution_cap.preferences_pb") }
        )
        val store = DataStoreInstallAttributionStore(dataStore)
        var gatewayCalls = 0
        val emptyGateway = object : InstallReferrerGateway {
            override suspend fun fetchOnce(timeoutMs: Long): InstallAttribution? {
                gatewayCalls++
                return null
            }
        }

        repeat(5) { assertNull(store.captureOnceIfNeeded(emptyGateway)) }

        // Reintenta, pero sin bucle infinito: el one-shot se cierra tras el tope.
        assertEquals(DataStoreInstallAttributionStore.MAX_ATTEMPTS, gatewayCalls)
        assertNull(store.attribution.first())
    }
}
