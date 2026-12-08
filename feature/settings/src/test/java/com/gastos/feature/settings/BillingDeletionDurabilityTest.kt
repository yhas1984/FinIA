package com.gastos.feature.settings

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.Purchase
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BillingDeletionDurabilityTest {
    private val dispatcher = StandardTestDispatcher()
    private val values = mutableMapOf<String, Any>()
    private val managers = mutableListOf<BillingManager>()
    private var writes = 0
    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var client: BillingEntitlementClient
    private val ok = mockk<BillingResult> { every { responseCode } returns BillingClient.BillingResponseCode.OK }

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putBoolean(any(), any()) } answers {
            writes++
            values[firstArg()] = secondArg<Boolean>()
            editor
        }
        every { editor.putLong(any(), any()) } answers {
            writes++
            values[firstArg()] = secondArg<Long>()
            editor
        }
        every { editor.putInt(any(), any()) } answers {
            writes++
            values[firstArg()] = secondArg<Int>()
            editor
        }
        every { editor.putString(any(), any()) } answers {
            writes++
            secondArg<String?>()?.let { values[firstArg()] = it }
            editor
        }
        every { editor.remove(any()) } answers {
            writes++
            values.remove(firstArg<String>())
            editor
        }
        every { editor.clear() } answers {
            writes++
            values.clear()
            editor
        }
        every { editor.commit() } returns true
        prefs = mockk {
            every { getBoolean(any(), any()) } answers { values[firstArg()] as? Boolean ?: secondArg() }
            every { getLong(any(), any()) } answers { values[firstArg()] as? Long ?: secondArg() }
            every { getInt(any(), any()) } answers { values[firstArg()] as? Int ?: secondArg() }
            every { getString(any(), any()) } answers { values[firstArg()] as? String ?: secondArg() }
            every { contains(any()) } answers { values.containsKey(firstArg()) }
            every { edit() } returns editor
        }
        context = mockk {
            every { getSharedPreferences(any(), any()) } returns prefs
            every { applicationInfo } returns ApplicationInfo().apply { flags = 0 }
            every { getString(any()) } returns "Verification unavailable"
        }
        mockkStatic(BillingClient::class)
        val builder = mockk<BillingClient.Builder>(relaxed = true)
        val billing = mockk<BillingClient>(relaxed = true)
        every { BillingClient.newBuilder(context) } returns builder
        every { builder.setListener(any()) } returns builder
        every { builder.enablePendingPurchases(any()) } returns builder
        every { builder.enableAutoServiceReconnection() } returns builder
        every { builder.build() } returns billing
        client = mockk {
            every { isEnabled } returns true
            every { isRequired } returns true
            every { validateStoredGrant(any(), any(), any()) } returns (System.currentTimeMillis() + 86_400_000)
        }
    }

    @After
    fun cleanup() {
        managers.forEach { manager ->
            val field = BillingManager::class.java.getDeclaredField("entitlementScope").apply { isAccessible = true }
            (field.get(manager) as CoroutineScope).cancel()
        }
        unmockkStatic(BillingClient::class)
        Dispatchers.resetMain()
    }

    private fun billingTest(block: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        try {
            block()
        } finally {
            managers.forEach { manager ->
                val field = BillingManager::class.java.getDeclaredField("entitlementScope").apply { isAccessible = true }
                (field.get(manager) as CoroutineScope).cancel()
            }
        }
    }

    private fun manager() = BillingManager(
        context,
        mockk(relaxed = true),
        client,
        SharedPreferencesBillingPreferences(prefs)
    ).also { managers += it }

    private fun purchase(token: String) = mockk<Purchase> {
        every { purchaseState } returns Purchase.PurchaseState.PURCHASED
        every { purchaseToken } returns token
        every { isAcknowledged } returns true
        every { products } returns listOf(BillingManager.PREMIUM_SKU)
    }

    @Test
    fun `after clear resume refresh and late callbacks do not write or repopulate`() = billingTest {
        values["play_premium"] = true
        values["signed_grant"] = "signed"
        values["grant_subject"] = "subject"
        values["ack_token"] = "ack"
        values["ai_ack_token"] = "ai-ack"
        values["last_sync_at"] = 1L
        val manager = manager()

        assertTrue(manager.clearForAccountDeletion())
        assertEquals(true, values["account_deleted"])
        assertFalse(values.containsKey("ack_token"))
        assertFalse(values.containsKey("signed_grant"))
        writes = 0

        manager.onAppResumed()
        manager.refreshNow(force = true)
        manager.onBillingSetupFinished(ok)
        manager.onPurchasesUpdated(ok, mutableListOf(purchase("late")))
        runCurrent()

        assertEquals(0, writes)
        assertFalse(values.containsKey("ack_token"))
        assertFalse(values.containsKey("signed_grant"))
        assertFalse(values.containsKey("last_sync_at"))
        assertFalse(manager.isPremium.value)
    }

    @Test
    fun `in flight entitlement verification is discarded after clear`() = billingTest {
        val pending = CompletableDeferred<EntitlementVerification>()
        coEvery { client.verifyPurchase(any(), any()) } coAnswers { pending.await() }
        val manager = manager()

        manager.onPurchasesUpdated(ok, mutableListOf(purchase("old")))
        runCurrent()
        assertTrue(manager.clearForAccountDeletion())

        pending.complete(
            EntitlementVerification.Valid(
                token = "signed",
                expiresAt = System.currentTimeMillis() + 86_400_000,
                purchaseHash = "subject"
            )
        )
        runCurrent()

        assertNull(values["signed_grant"])
        assertNull(values["grant_subject"])
        assertFalse(manager.isPremium.value)
    }

    @Test
    fun `a new sign in removes the deletion seal`() = billingTest {
        values["account_deleted"] = true
        val manager = manager()

        // Un arranque con la cuenta sellada no intenta conectar con Play.
        assertFalse(manager.isConnecting.value)

        manager.onAccountSignedIn()
        runCurrent()

        assertFalse(values.containsKey("account_deleted"))
        assertFalse(manager.isPremium.value)
    }
}
