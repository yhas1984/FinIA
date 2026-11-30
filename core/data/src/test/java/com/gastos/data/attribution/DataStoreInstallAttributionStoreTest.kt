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
    fun `does not retry gateway after null result on first boot`() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tmp.newFolder(), "attribution_null.preferences_pb") }
        )
        val store = DataStoreInstallAttributionStore(dataStore)
        var gatewayCalls = 0
        val emptyGateway = object : InstallReferrerGateway {
            override suspend fun fetchOnce(timeoutMs: Long): InstallAttribution? {
                gatewayCalls++
                return null
            }
        }

        assertNull(store.captureOnceIfNeeded(emptyGateway))
        assertNull(store.captureOnceIfNeeded(emptyGateway))
        assertEquals(1, gatewayCalls)
    }
}
