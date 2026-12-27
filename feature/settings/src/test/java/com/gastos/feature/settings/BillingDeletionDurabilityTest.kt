package com.gastos.feature.settings

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.Purchase
import com.gastos.repository.AccountAuthRepository
import com.gastos.repository.AccountSessionStore
import com.gastos.repository.AccountSubscriptionRepository
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.SubscriptionInfo
import com.gastos.repository.ApiResult
import com.gastos.repository.FinAiApiClient
import com.gastos.repository.GoogleSessionSignOut
import com.gastos.repository.LocalDataCleaner
import com.gastos.storage.UserLocalDataRegistry
import com.gastos.storage.UserStorageCleaner
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.Runs
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class BillingDeletionDurabilityTest {
    private val dispatcher = StandardTestDispatcher()
    private val encryptedValues = mutableMapOf<String, Any>()
    private val legacyValues = mutableMapOf<String, Any>()
    private val managers = mutableListOf<BillingManager>()
    private var writes = 0
    private lateinit var context: Context
    private lateinit var encryptedPrefs: SharedPreferences
    private lateinit var legacyPrefs: SharedPreferences
    private lateinit var client: BillingEntitlementClient
    private val ok = mockk<BillingResult> { every { responseCode } returns BillingClient.BillingResponseCode.OK }

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        encryptedPrefs = newSharedPreferences(encryptedValues)
        legacyPrefs = newSharedPreferences(legacyValues)
        context = mockk {
            every { getSharedPreferences(LEGACY_BILLING_PREFS, any()) } returns legacyPrefs
            every { getSharedPreferences(any(), any()) } returns legacyPrefs
            every { applicationInfo } returns ApplicationInfo().apply { flags = 0 }
            every { dataDir } returns File(System.getProperty("java.io.tmpdir"), "finai-billing-test-${System.nanoTime()}")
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

    private fun newSharedPreferences(values: MutableMap<String, Any>): SharedPreferences {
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
        return mockk {
            every { getBoolean(any(), any()) } answers { values[firstArg()] as? Boolean ?: secondArg() }
            every { getLong(any(), any()) } answers { values[firstArg()] as? Long ?: secondArg() }
            every { getInt(any(), any()) } answers { values[firstArg()] as? Int ?: secondArg() }
            every { getString(any(), any()) } answers { values[firstArg()] as? String ?: secondArg() }
            every { contains(any()) } answers { values.containsKey(firstArg()) }
            every { edit() } returns editor
        }
    }

    @After
    fun cleanup() {
        cancelManagers()
        unmockkStatic(BillingClient::class)
        Dispatchers.resetMain()
    }

    private fun cancelManagers() {
        managers.forEach { manager ->
            val field = BillingManager::class.java.getDeclaredField("entitlementScope").apply { isAccessible = true }
            (field.get(manager) as CoroutineScope).cancel()
        }
    }

    private fun billingTest(block: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        try {
            block()
        } finally {
            cancelManagers()
        }
    }

    private fun manager(
        preferences: BillingPreferences = SharedPreferencesBillingPreferences(encryptedPrefs)
    ) = BillingManager(
        context,
        mockk(relaxed = true),
        client,
        preferences
    ).also { managers += it }

    private fun purchase(token: String) = mockk<Purchase> {
        every { purchaseState } returns Purchase.PurchaseState.PURCHASED
        every { purchaseToken } returns token
        every { isAcknowledged } returns true
        every { productsList } returns listOf(Purchase.Product(BillingManager.PREMIUM_SKU, 1))
    }

    private fun aiPurchase(token: String) = mockk<Purchase> {
        every { purchaseState } returns Purchase.PurchaseState.PURCHASED
        every { purchaseToken } returns token
        every { isAcknowledged } returns true
        every { productsList } returns listOf(Purchase.Product(BillingManager.AI_SUBSCRIPTION_SKU, 1))
    }

    @Test
    fun `ai subscription alone grants effective premium without lifetime pro`() = billingTest {
        val manager = manager()

        manager.handleSubscriptionPurchases(listOf(aiPurchase("ai-token")))

        assertTrue(manager.isPremium.value)
        assertFalse(manager.hasLifetimePro.value)
        assertEquals(true, encryptedValues["ai_subscription_active"])
    }

    @Test
    fun `cancelling ai subscription removes effective premium`() = billingTest {
        val manager = manager()
        manager.handleSubscriptionPurchases(listOf(aiPurchase("ai-token")))
        assertTrue(manager.isPremium.value)

        manager.handleSubscriptionPurchases(emptyList())

        assertFalse(manager.isPremium.value)
        assertFalse(manager.hasLifetimePro.value)
        assertEquals(false, encryptedValues["ai_subscription_active"])
    }

    @Test
    fun `cancelling ai keeps lifetime pro when it was already bought`() = billingTest {
        encryptedValues["play_premium"] = true
        encryptedValues["signed_grant"] = "signed"
        encryptedValues["grant_subject"] = "subject"
        encryptedValues["last_verified_at"] = System.currentTimeMillis()
        val manager = manager()
        manager.handleSubscriptionPurchases(listOf(aiPurchase("ai-token")))
        assertTrue(manager.hasLifetimePro.value)
        assertTrue(manager.isPremium.value)

        manager.handleSubscriptionPurchases(emptyList())

        assertTrue(manager.hasLifetimePro.value)
        assertTrue(manager.isPremium.value)
    }

    @Test
    fun `after clear resume refresh and late callbacks do not write or repopulate`() = billingTest {
        encryptedValues["play_premium"] = true
        encryptedValues["signed_grant"] = "signed"
        encryptedValues["grant_subject"] = "subject"
        encryptedValues["last_verified_at"] = System.currentTimeMillis()
        encryptedValues["ack_token"] = "ack"
        encryptedValues["ai_ack_token"] = "ai-ack"
        encryptedValues["ai_subscription_active"] = true
        encryptedValues["last_sync_at"] = 1L
        val manager = manager()

        assertTrue(manager.isPremium.value)
        assertTrue(manager.hasLifetimePro.value)
        assertTrue(manager.clearForAccountDeletion())
        assertEquals(true, encryptedValues["account_deleted"])
        assertEquals(true, legacyValues["account_deleted"])
        assertFalse(encryptedValues.containsKey("ack_token"))
        assertFalse(encryptedValues.containsKey("signed_grant"))
        writes = 0

        manager.onAppResumed()
        manager.refreshNow(force = true)
        manager.onBillingSetupFinished(ok)
        manager.onPurchasesUpdated(ok, mutableListOf())
        runCurrent()

        assertEquals(0, writes)
        assertFalse(encryptedValues.containsKey("ack_token"))
        assertFalse(encryptedValues.containsKey("signed_grant"))
        assertFalse(encryptedValues.containsKey("last_sync_at"))
        assertFalse(legacyValues.containsKey("ack_token"))
        assertFalse(manager.isPremium.value)
        assertFalse(manager.hasLifetimePro.value)
        assertFalse(manager.isAiSubscriptionActive.value)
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

        assertNull(encryptedValues["signed_grant"])
        assertNull(legacyValues["signed_grant"])
        assertNull(encryptedValues["grant_subject"])
        assertFalse(manager.isPremium.value)
    }

    @Test
    fun `a sealed restart reads the legacy marker and hides old entitlements`() = billingTest {
        // El sello puede quedar solo en el almacén heredado tras el wipe local.
        legacyValues["account_deleted"] = true
        legacyValues["play_premium"] = true
        legacyValues["ai_subscription_active"] = true
        val manager = manager()

        // Un arranque con la cuenta sellada no intenta conectar con Play.
        assertFalse(manager.isConnecting.value)
        assertFalse(manager.isPremium.value)
        assertFalse(manager.isAiSubscriptionActive.value)

        manager.onAccountSignedIn()
        runCurrent()

        assertFalse(encryptedValues.containsKey("account_deleted"))
        assertFalse(legacyValues.containsKey("account_deleted"))
    }

    @Test
    fun `a throwing clear still writes the seal and reports partial cleanup`() = billingTest {
        val throwing = object : BillingPreferences by InMemoryBillingPreferences(
            mapOf("ack_token" to "ack", "signed_grant" to "signed")
        ) {
            override fun clear(): Boolean = throw IllegalStateException("disco lleno")
        }
        val manager = manager(throwing)

        assertFalse(manager.clearForAccountDeletion())
        assertEquals(true, throwing.snapshot()["account_deleted"])
        assertEquals(true, legacyValues["account_deleted"])
        assertFalse(manager.isConnecting.value)
        assertNull(manager.purchaseError.value)
    }

    @Test
    fun `a failed rearm keeps the seal and never connects`() = billingTest {
        val sealed = object : BillingPreferences by InMemoryBillingPreferences(
            mapOf("account_deleted" to true)
        ) {
            override fun removeAll(keys: Set<String>): Boolean =
                throw IllegalStateException("prefs bloqueadas")
        }
        val manager = manager(sealed)

        manager.onAccountSignedIn()
        runCurrent()

        assertEquals(true, sealed.snapshot()["account_deleted"])
        assertEquals(true, legacyValues["account_deleted"])
        assertFalse(manager.isConnecting.value)
        assertFalse(manager.isPremium.value)
        verify(exactly = 0) { BillingClient.newBuilder(context) }
    }

    @Test
    fun `a migrated seal plus a later keystore failure still starts sealed`() = billingTest {
        val legacy = InMemoryBillingPreferences(mapOf("account_deleted" to true))
        val encrypted = InMemoryBillingPreferences()
        assertTrue(migrateLegacyBillingPreferences(legacy, encrypted))
        val fallback = openBillingPreferences(
            openEncrypted = { throw IllegalStateException("Keystore invalidado") },
            legacy = legacy,
            fallback = ::InMemoryBillingPreferences
        )
        val manager = manager(fallback)

        assertTrue(manager.sealedForTest())
        assertFalse(manager.isConnecting.value)
        verify(exactly = 0) { BillingClient.newBuilder(context) }
    }

    @Test
    fun `a confirmed purchase reopens billing without a new sign in`() = billingTest {
        legacyValues["account_deleted"] = true
        coEvery { client.verifyPurchase(any(), any()) } returns EntitlementVerification.Valid(
            token = "signed",
            expiresAt = System.currentTimeMillis() + 86_400_000,
            purchaseHash = "subject"
        )
        val manager = manager()

        manager.onPurchasesUpdated(ok, mutableListOf(purchase("new")))
        runCurrent()

        assertFalse(legacyValues.containsKey("account_deleted"))
        assertTrue(manager.isPremium.value)
    }

    @Test
    fun `account deletion wipes legacy prefs before writing the durable seal`() = billingTest {
        val first = manager(InMemoryBillingPreferences(mapOf("ack_token" to "ack", "signed_grant" to "signed")))
        val storage = UserStorageCleaner(
            directories = emptyList(),
            sharedPreferencesNames = listOf(UserLocalDataRegistry.BILLING_PREFERENCES),
            clearSharedPreferences = { name ->
                if (name == UserLocalDataRegistry.BILLING_PREFERENCES) {
                    legacyPrefs.edit().clear().commit()
                } else {
                    true
                }
            }
        )
        val auth = mockk<AccountAuthRepository>(relaxed = true)
        coEvery { auth.currentIdToken(any()) } returns "id-token"
        coEvery { auth.signOut() } just Runs
        val api = mockk<FinAiApiClient>(relaxed = true)
        coEvery { api.deleteAccount(any()) } returns ApiResult.Success(Unit)
        val subscriptions = mockk<AccountSubscriptionRepository>(relaxed = true)
        coEvery { subscriptions.signOutLocal() } just Runs
        val coordinator = AccountDeletionCoordinator(
            auth = auth,
            api = api,
            subscriptionRepository = subscriptions,
            localDataCleaner = object : LocalDataCleaner {
                override suspend fun clearLocalData() = storage.clear()
            },
            googleSessionSignOut = mockk<GoogleSessionSignOut>(relaxed = true),
            localStateCleaner = object : AccountLocalStateCleaner {
                override suspend fun clearWalletCapture(): Boolean = true
                override suspend fun clearBillingState(): Boolean = first.clearForAccountDeletion()
            }
        )

        assertEquals(DeleteAccountResult.Deleted(), coordinator.delete(deleteLocalData = true))
        assertEquals(true, legacyValues["account_deleted"])
        assertFalse(legacyValues.containsKey("ack_token"))

        // Reinicio con el Keystore todavía caído: solo queda el marcador heredado.
        val restarted = manager(InMemoryBillingPreferences())
        assertTrue(restarted.sealedForTest())
        assertFalse(restarted.isConnecting.value)
        assertFalse(restarted.isPremium.value)
        verify(exactly = 1) { BillingClient.newBuilder(context) }
    }

    @Test
    fun `after deletion and rearm a newly linked session grants premium without restart`() = billingTest {
        val sessionState = MutableStateFlow(AccountSessionState())
        val store = mockk<AccountSessionStore>(relaxed = true) {
            every { state } returns sessionState
        }
        val manager = BillingManager(
            context,
            mockk(relaxed = true),
            client,
            SharedPreferencesBillingPreferences(encryptedPrefs),
            store
        ).also { managers += it }
        assertTrue(manager.clearForAccountDeletion())

        manager.onAccountSignedIn()
        runCurrent()

        // La sesión llega después del rearmado, como en un vínculo nuevo.
        sessionState.value = AccountSessionState(
            sessionToken = "new-session",
            subscription = SubscriptionInfo(
                productId = "finai_ai_150",
                basePlanId = "mensual",
                estado = "ACTIVA"
            ),
            managedAiEnabled = true,
            lastStatusAtMs = System.currentTimeMillis()
        )
        runCurrent()

        assertTrue(manager.isPremium.value)
    }

    private fun BillingManager.sealedForTest(): Boolean =
        BillingManager::class.java.getDeclaredField("accountDeleted")
            .apply { isAccessible = true }
            .getBoolean(this)
}
