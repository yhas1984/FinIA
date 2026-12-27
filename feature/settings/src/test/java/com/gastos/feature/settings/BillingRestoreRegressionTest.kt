package com.gastos.feature.settings

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesResponseListener
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.ArrayDeque

/**
 * Regresiones del Pro de por vida:
 * - Play responde ITEM_ALREADY_OWNED porque la compra existe, pero la caché local caducó.
 * - Una única consulta INAPP vacía (caché fría) no puede borrar la compra verificada.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BillingRestoreRegressionTest {
    private val dispatcher = StandardTestDispatcher()
    private val values = mutableMapOf<String, Any>()
    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var entitlementClient: BillingEntitlementClient
    private lateinit var billing: BillingClient
    private val managers = mutableListOf<BillingManager>()

    private val ok = mockk<BillingResult> {
        every { responseCode } returns BillingClient.BillingResponseCode.OK
    }
    private val alreadyOwned = mockk<BillingResult> {
        every { responseCode } returns BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED
    }
    private var queryResponses = ArrayDeque<Pair<BillingResult, List<Purchase>>>()
    private var billingReady = true

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putBoolean(any(), any()) } answers {
            values[firstArg()] = secondArg<Boolean>(); editor
        }
        every { editor.putLong(any(), any()) } answers {
            values[firstArg()] = secondArg<Long>(); editor
        }
        every { editor.putInt(any(), any()) } answers {
            values[firstArg()] = secondArg<Int>(); editor
        }
        every { editor.putString(any(), any()) } answers {
            secondArg<String?>()?.let { values[firstArg()] = it }; editor
        }
        every { editor.remove(any()) } answers {
            values.remove(firstArg<String>()); editor
        }
        prefs = mockk {
            every { getBoolean(any(), any()) } answers {
                values[firstArg()] as? Boolean ?: secondArg()
            }
            every { getLong(any(), any()) } answers {
                values[firstArg()] as? Long ?: secondArg()
            }
            every { getInt(any(), any()) } answers {
                values[firstArg()] as? Int ?: secondArg()
            }
            every { getString(any(), any()) } answers {
                values[firstArg()] as? String ?: secondArg()
            }
            every { contains(any()) } answers { values.containsKey(firstArg()) }
            every { edit() } returns editor
        }
        context = mockk {
            every { getSharedPreferences(any(), any()) } returns prefs
            every { applicationInfo } returns ApplicationInfo().apply { flags = 0 }
            every { getString(any()) } returns "Verification unavailable"
        }
        mockkStatic(BillingClient::class)
        // Los builders de Billing usan TextUtils; en la JVM de test no está implementado.
        mockkStatic(android.text.TextUtils::class)
        every { android.text.TextUtils.isEmpty(any()) } answers {
            val value = firstArg<CharSequence?>()
            value == null || value.isEmpty()
        }
        mockkStatic(android.util.Log::class)
        every { android.util.Log.d(any<String>(), any<String>()) } returns 0
        every { android.util.Log.e(any<String>(), any<String>()) } returns 0
        every { android.util.Log.w(any<String>(), any<String>()) } returns 0
        every { android.util.Log.i(any<String>(), any<String>()) } returns 0
        every { android.util.Log.v(any<String>(), any<String>()) } returns 0
        every { android.util.Log.e(any<String>(), any<String>(), any<Throwable>()) } returns 0
        every { android.util.Log.w(any<String>(), any<String>(), any<Throwable>()) } returns 0
        val builder = mockk<BillingClient.Builder>(relaxed = true)
        billing = mockk(relaxed = true)
        every { BillingClient.newBuilder(context) } returns builder
        every { builder.setListener(any()) } returns builder
        every { builder.enablePendingPurchases(any()) } returns builder
        every { builder.enableAutoServiceReconnection() } returns builder
        every { builder.build() } returns billing
        every { billing.isReady } answers { billingReady }
        // La reconexión de confirmación simula cerrar y abrir el cliente de Play.
        every { billing.endConnection() } answers { billingReady = false }
        every { billing.startConnection(any()) } answers {
            billingReady = true
            firstArg<BillingClientStateListener>().onBillingSetupFinished(ok)
        }
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            val listener = secondArg<PurchasesResponseListener>()
            val response = if (queryResponses.isEmpty()) ok to emptyList() else queryResponses.removeFirst()
            listener.onQueryPurchasesResponse(response.first, response.second)
        }
        entitlementClient = mockk {
            every { isEnabled } returns true
            every { isRequired } returns true
            every { validateStoredGrant(any(), any(), any()) } returns (System.currentTimeMillis() + 86_400_000L)
        }
    }

    private fun stopManagers() {
        managers.forEach { manager ->
            val field = BillingManager::class.java.getDeclaredField("entitlementScope")
                .apply { isAccessible = true }
            (field.get(manager) as CoroutineScope).cancel()
        }
    }

    /** Cancela el vigilante de entitlement antes de que runTest intente vaciar el scheduler. */
    private fun billingTest(block: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        try {
            block()
        } finally {
            stopManagers()
        }
    }

    @After
    fun cleanup() {
        stopManagers()
        unmockkStatic(BillingClient::class)
        unmockkStatic(android.text.TextUtils::class)
        unmockkStatic(android.util.Log::class)
        Dispatchers.resetMain()
    }

    private fun manager(): BillingManager = BillingManager(
        context,
        mockk(relaxed = true),
        entitlementClient,
        SharedPreferencesBillingPreferences(prefs)
    ).also { managers += it }

    private fun purchase(token: String, productId: String = BillingManager.PREMIUM_SKU) = mockk<Purchase> {
        every { purchaseState } returns Purchase.PurchaseState.PURCHASED
        every { purchaseToken } returns token
        every { isAcknowledged } returns true
        every { productsList } returns listOf(Purchase.Product(productId, 1))
    }

    private fun seedVerified(at: Long = System.currentTimeMillis()) {
        values["play_premium"] = true
        values["last_verified_at"] = at
        values["signed_grant"] = "signed"
        values["grant_subject"] = "subject"
    }

    private fun setField(manager: BillingManager, name: String, value: Any?) {
        BillingManager::class.java.getDeclaredField(name).apply { isAccessible = true }.set(manager, value)
    }

    private fun getField(manager: BillingManager, name: String): Any? =
        BillingManager::class.java.getDeclaredField(name).apply { isAccessible = true }.get(manager)

    private fun aiPending(token: String = "ai-pending") = mockk<Purchase> {
        every { purchaseState } returns Purchase.PurchaseState.PENDING
        every { purchaseToken } returns token
        every { productsList } returns listOf(Purchase.Product(BillingManager.AI_SUBSCRIPTION_SKU, 1))
    }

    @Test
    fun `ITEM_ALREADY_OWNED in the lifetime flow restores instead of showing a raw error`() = billingTest {
        val manager = manager()
        setField(
            manager,
            "_productDetails",
            kotlinx.coroutines.flow.MutableStateFlow(mockk<ProductDetails>(relaxed = true))
        )
        every { billing.launchBillingFlow(any(), any()) } returns alreadyOwned
        queryResponses.addLast(ok to listOf(purchase("owned")))
        queryResponses.addLast(ok to emptyList()) // suscripciones IA
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Valid("grant", System.currentTimeMillis() + 86_400_000L, "hash")

        manager.launchBillingFlow(mockk<Activity>(relaxed = true))
        runCurrent()

        assertNull(manager.purchaseError.value)
        assertTrue(manager.hasLifetimePro.value)
        verify(exactly = 1) { billing.launchBillingFlow(any(), any()) }
    }

    @Test
    fun `ITEM_ALREADY_OWNED in the AI subscription flow restores the subscription`() = billingTest {
        val manager = manager()
        val offer = AiPlanOffer(
            basePlanId = BillingCatalog.AI_BASE_PLAN_MONTHLY,
            offerToken = "offer-token",
            priceSummary = "5,99 €/mes"
        )
        setField(manager, "_aiPlanOffers", kotlinx.coroutines.flow.MutableStateFlow(listOf(offer)))
        setField(manager, "_aiProductDetails", kotlinx.coroutines.flow.MutableStateFlow(mockk<ProductDetails>(relaxed = true)))
        every { billing.launchBillingFlow(any(), any()) } returns alreadyOwned
        queryResponses.addLast(ok to listOf(purchase("ai-token", BillingManager.AI_SUBSCRIPTION_SKU)))

        manager.launchSubscriptionFlow(mockk<Activity>(relaxed = true), BillingCatalog.AI_BASE_PLAN_MONTHLY)
        runCurrent()

        assertNull(manager.purchaseError.value)
        assertTrue(manager.isAiSubscriptionActive.value)
    }

    @Test
    fun `one empty INAPP query keeps a verified lifetime purchase and the next confirms absence`() =
        billingTest {
            seedVerified()
            val manager = manager()
            assertTrue(manager.hasLifetimePro.value)

            queryResponses.addLast(ok to emptyList()) // primera consulta fría
            queryResponses.addLast(ok to emptyList()) // suscripciones IA
            manager.queryPurchases()
            runCurrent()

            assertTrue("una consulta vacía no puede revocar", manager.hasLifetimePro.value)
            assertTrue(values["play_premium"] as? Boolean == true)
            assertTrue(manager.billingNotice.value.orEmpty().contains("Comprobando", ignoreCase = true))

            // La comprobación de confirmación vuelve vacía: ahora sí es una ausencia confirmada.
            queryResponses.addLast(ok to emptyList())
            queryResponses.addLast(ok to emptyList())
            advanceTimeBy(4_000L)
            runCurrent()
            verify(exactly = 1) { billing.endConnection() }
            verify(exactly = 1) { billing.startConnection(any()) }
            verify(exactly = 4) { billing.queryPurchasesAsync(any(), any()) }

            assertFalse(manager.hasLifetimePro.value)
            assertEquals(false, values["play_premium"])
            assertTrue(manager.isPurchaseStateKnown.value)
        }

    @Test
    fun `startup with stored pro and expired verification restores after Play answers`() = billingTest {
        seedVerified(at = System.currentTimeMillis() - 8L * 24L * 60L * 60L * 1000L)
        val manager = manager()

        assertFalse("la caché caducada no concede Pro", manager.hasLifetimePro.value)
        assertTrue("pero la compra sigue guardada", manager.hasStoredLifetimePro.value)
        assertFalse("la UI no debe ofrecer comprar mientras comprueba", manager.isPurchaseStateKnown.value)
        assertEquals(true, values["play_premium"])

        queryResponses.addLast(ok to listOf(purchase("old-but-owned")))
        queryResponses.addLast(ok to emptyList())
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Valid("grant", System.currentTimeMillis() + 86_400_000L, "hash")

        manager.queryPurchases()
        runCurrent()

        assertTrue(manager.hasLifetimePro.value)
        assertTrue(manager.isPurchaseStateKnown.value)
    }

    @Test
    fun `a valid cached pro is not presented as confirmed until Play answers`() = billingTest {
        seedVerified()
        val manager = manager()

        assertTrue("el grant firmado conserva el acceso", manager.hasLifetimePro.value)
        assertTrue(manager.hasStoredLifetimePro.value)
        assertFalse(
            "P1: la UI debe mostrar Comprobando, no Pro activo",
            manager.isPurchaseStateKnown.value
        )

        queryResponses.addLast(ok to listOf(purchase("owned-current")))
        queryResponses.addLast(ok to emptyList())
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Valid("grant", System.currentTimeMillis() + 86_400_000L, "hash")

        manager.queryPurchases()
        runCurrent()

        assertTrue(manager.hasLifetimePro.value)
        assertTrue(manager.isPurchaseStateKnown.value)
    }

    @Test
    fun `a cross-account stored pro is revoked after two empty queries and allows purchase`() =
        billingTest {
            seedVerified()
            val manager = manager()
            assertTrue(manager.hasLifetimePro.value)
            assertFalse(manager.isPurchaseStateKnown.value)

            queryResponses.addLast(ok to emptyList()) // primera consulta fría
            queryResponses.addLast(ok to emptyList()) // suscripciones IA
            manager.queryPurchases()
            runCurrent()

            assertTrue("una consulta vacía no revoca todavía", manager.hasLifetimePro.value)

            queryResponses.addLast(ok to emptyList())
            queryResponses.addLast(ok to emptyList())
            advanceTimeBy(4_000L)
            runCurrent()

            assertFalse("la cuenta actual no tiene la compra", manager.hasLifetimePro.value)
            assertFalse(manager.hasStoredLifetimePro.value)
            assertTrue(manager.isPurchaseStateKnown.value)
            assertTrue(
                "sin compra confirmada ya se puede ofrecer comprar",
                premiumBuyVisible(
                    hasLifetimePro = manager.hasLifetimePro.value,
                    hasStoredLifetimePro = manager.hasStoredLifetimePro.value,
                    isPurchaseStateKnown = manager.isPurchaseStateKnown.value,
                    isBillingConnecting = manager.isConnecting.value,
                    hasPrice = true,
                    staticFlow = false
                )
            )
            assertNull(values["signed_grant"])
            assertEquals(false, values["play_premium"])
        }

    @Test
    fun `launching a purchase with a stored lifetime pro never reaches Play`() = billingTest {
        seedVerified(at = System.currentTimeMillis() - 8L * 24L * 60L * 60L * 1000L)
        val manager = manager()
        setField(
            manager,
            "_productDetails",
            kotlinx.coroutines.flow.MutableStateFlow(mockk<ProductDetails>(relaxed = true))
        )

        manager.launchBillingFlow(mockk<Activity>(relaxed = true))
        runCurrent()

        verify(exactly = 0) { billing.launchBillingFlow(any(), any()) }
        val notice = manager.billingNotice.value.orEmpty()
        assertTrue(notice.contains("Restaur", ignoreCase = true) || notice.contains("Comprobando", ignoreCase = true))
    }

    @Test
    fun `a pending AI subscription never opens a second checkout`() = billingTest {
        val manager = manager()
        manager.handleSubscriptionPurchases(listOf(aiPending()))
        assertTrue(manager.hasAiPendingPurchase.value)

        manager.launchSubscriptionFlow(
            mockk<Activity>(relaxed = true),
            BillingCatalog.AI_BASE_PLAN_MONTHLY
        )
        runCurrent()

        verify(exactly = 0) { billing.launchBillingFlow(any(), any()) }
        assertTrue(
            manager.billingNotice.value.orEmpty().contains("pendiente", ignoreCase = true)
        )
    }

    @Test
    fun `revoking the lifetime purchase keeps the AI pending flag`() = billingTest {
        val manager = manager()
        manager.handleSubscriptionPurchases(listOf(aiPending()))

        val revoke = BillingManager::class.java
            .getDeclaredMethod("revokePremium", String::class.java)
            .apply { isAccessible = true }
        revoke.invoke(manager, null as String?)
        runCurrent()

        assertTrue("el pendiente de IA no comparte flag con el pago único", manager.hasAiPendingPurchase.value)
        assertFalse(manager.hasPendingPurchase.value)
    }

    @Test
    fun `a purchase charged by Play keeps pro while the server is unavailable`() = billingTest {
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Unavailable
        val manager = manager()

        manager.onPurchasesUpdated(ok, mutableListOf(purchase("fresh")))
        runCurrent()

        assertTrue("Play confirmó el cobro: Pro optimista", manager.hasLifetimePro.value)
        assertTrue(manager.hasStoredLifetimePro.value)
        assertNull("la gracia optimista no renueva la verificación", values["last_verified_at"])
        val notice = manager.billingNotice.value.orEmpty()
        assertTrue(notice.contains("Verific", ignoreCase = true))
        assertFalse(notice.contains("Restaurar", ignoreCase = true))

        // Sin respuesta del servidor, la gracia caduca y el vigilante retira el Pro optimista.
        values["unverified_play_premium_until"] = System.currentTimeMillis() - 1L
        advanceTimeBy(30_001L)
        runCurrent()

        assertFalse(manager.hasLifetimePro.value)
    }

    @Test
    fun `a pending lifetime purchase clears the confirmation retry flag`() = billingTest {
        val manager = manager()
        setField(manager, "premiumConfirmationPending", true)
        val pending = mockk<Purchase> {
            every { purchaseState } returns Purchase.PurchaseState.PENDING
            every { productsList } returns listOf(Purchase.Product(BillingManager.PREMIUM_SKU, 1))
        }
        queryResponses.addLast(ok to listOf(pending))
        queryResponses.addLast(ok to emptyList())

        manager.queryPurchases()
        runCurrent()

        assertEquals(false, getField(manager, "premiumConfirmationPending"))
        assertTrue(manager.hasPendingPurchase.value)
    }

    @Test
    fun `a failed query shows an error instead of endless checking`() = billingTest {
        val manager = manager()
        val unavailable = mockk<BillingResult> {
            every { responseCode } returns BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE
        }
        queryResponses.addLast(unavailable to emptyList())
        queryResponses.addLast(unavailable to emptyList())

        manager.queryPurchases()
        runCurrent()

        assertFalse(manager.isPurchaseStateKnown.value)
        assertNotNull(manager.purchaseError.value)
    }

    @Test
    fun `the empty-query reconnect waits while a checkout is open`() = billingTest {
        val manager = manager()
        setField(manager, "purchaseFlowActive", true)
        setField(manager, "purchaseFlowStartedAt", System.currentTimeMillis())
        queryResponses.addLast(ok to emptyList())
        queryResponses.addLast(ok to emptyList())

        manager.queryPurchases()
        runCurrent()
        advanceTimeBy(4_000L)
        runCurrent()

        verify(exactly = 0) { billing.endConnection() }
    }

    @Test
    fun `a revoked purchase never regains pro from a later Play query`() = billingTest {
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Revoked
        val manager = manager()

        manager.onPurchasesUpdated(ok, mutableListOf(purchase("revoked-token")))
        runCurrent()

        assertFalse(manager.hasLifetimePro.value)
        assertEquals("revoked-token", values["revoked_purchase_token"])

        // Play aún no propagó el reembolso y vuelve a devolver la misma compra.
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Unavailable
        queryResponses.addLast(ok to listOf(purchase("revoked-token")))
        queryResponses.addLast(ok to emptyList())
        manager.queryPurchases()
        runCurrent()

        assertFalse("un token revocado no recupera Pro", manager.hasLifetimePro.value)
        assertNull("tampoco recibe una gracia nueva", values["unverified_play_premium_until"])
    }

    @Test
    fun `a server invalid never keeps pro through the optimistic grace`() = billingTest {
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Invalid
        val manager = manager()

        manager.onPurchasesUpdated(ok, mutableListOf(purchase("invalid-token")))
        runCurrent()

        assertFalse(manager.hasLifetimePro.value)
        assertNull(values["unverified_play_premium_until"])
        assertEquals("invalid-token", values["denied_purchase_token"])

        // Repetir la consulta tampoco rearma la gracia ni devuelve el acceso.
        queryResponses.addLast(ok to listOf(purchase("invalid-token")))
        queryResponses.addLast(ok to emptyList())
        manager.queryPurchases()
        runCurrent()

        assertFalse(manager.hasLifetimePro.value)
        assertNull(values["unverified_play_premium_until"])
    }

    @Test
    fun `a transient invalid does not erase an already verified grant`() = billingTest {
        seedVerified()
        val verifiedAt = values["last_verified_at"]
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Invalid
        val manager = manager()

        manager.onPurchasesUpdated(ok, mutableListOf(purchase("verified-token")))
        runCurrent()

        assertTrue("un 401 no borra un grant ya verificado", manager.hasLifetimePro.value)
        assertEquals("tampoco renueva la verificación", verifiedAt, values["last_verified_at"])
        assertNull("pero no concede ni mantiene gracia", values["unverified_play_premium_until"])
    }

    @Test
    fun `an expired optimistic grace is not renewed for the same purchase`() = billingTest {
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Unavailable
        val manager = manager()
        manager.onPurchasesUpdated(ok, mutableListOf(purchase("grace-token")))
        runCurrent()
        assertTrue(manager.hasLifetimePro.value)

        // La gracia caduca y el vigilante retira el acceso.
        values["unverified_play_premium_until"] = System.currentTimeMillis() - 1L
        setField(manager, "playEntitled", false)

        queryResponses.addLast(ok to listOf(purchase("grace-token")))
        queryResponses.addLast(ok to emptyList())
        manager.queryPurchases()
        runCurrent()

        assertFalse("la misma compra no rearma la gracia", manager.hasLifetimePro.value)
        assertNull(values["unverified_play_premium_until"])
    }

    @Test
    fun `a new purchase token gets its own optimistic grace`() = billingTest {
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Unavailable
        val manager = manager()
        manager.onPurchasesUpdated(ok, mutableListOf(purchase("old-token")))
        runCurrent()

        values["unverified_play_premium_until"] = System.currentTimeMillis() - 1L
        setField(manager, "playEntitled", false)

        manager.onPurchasesUpdated(ok, mutableListOf(purchase("new-token")))
        runCurrent()

        assertTrue(manager.hasLifetimePro.value)
        assertEquals("new-token", values["optimistic_grace_token"])
        val until = values["unverified_play_premium_until"] as? Long
        assertTrue(until != null && until > System.currentTimeMillis())
    }

    @Test
    fun `a single empty subscription query keeps the AI pending checkout blocked`() = billingTest {
        val manager = manager()
        manager.handleSubscriptionPurchases(listOf(aiPending()))
        assertTrue(manager.hasAiPendingPurchase.value)

        manager.handleSubscriptionPurchases(emptyList())
        assertTrue("un vacío aislado no suelta el pendiente", manager.hasAiPendingPurchase.value)

        manager.launchSubscriptionFlow(
            mockk<Activity>(relaxed = true),
            BillingCatalog.AI_BASE_PLAN_MONTHLY
        )
        runCurrent()
        verify(exactly = 0) { billing.launchBillingFlow(any(), any()) }

        manager.handleSubscriptionPurchases(emptyList())
        assertTrue(
            "un segundo vacío en la misma conexión tampoco confirma la ausencia",
            manager.hasAiPendingPurchase.value
        )

        // Una conexión nueva sí convierte el siguiente vacío en confirmación.
        manager.onBillingSetupFinished(ok)
        runCurrent()

        assertFalse("el vacío tras reconectar sí lo suelta", manager.hasAiPendingPurchase.value)
    }

    @Test
    fun `two subscription empties on the same connection do not release the AI pending`() = billingTest {
        val manager = manager()
        manager.handleSubscriptionPurchases(listOf(aiPending()))

        manager.handleSubscriptionPurchases(emptyList())
        manager.handleSubscriptionPurchases(emptyList())

        assertTrue(
            "dos vacíos de la misma caché no confirman que la suscripción desapareció",
            manager.hasAiPendingPurchase.value
        )
    }

    @Test
    fun `a stale INAPP query after the reconnect cannot revoke a verified purchase`() = billingTest {
        seedVerified()
        val manager = manager()
        assertTrue(manager.hasLifetimePro.value)

        // Primer vacío: la compra verificada sigue y se programa la reconexión de 3 s.
        queryResponses.addLast(ok to emptyList())
        queryResponses.addLast(ok to emptyList())
        manager.queryPurchases()
        runCurrent()
        assertFalse(manager.isPurchaseStateKnown.value)

        // Retiene la respuesta de una consulta lanzada antes de la reconexión.
        val held = mutableListOf<PurchasesResponseListener>()
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            held += secondArg<PurchasesResponseListener>()
        }
        manager.refreshNow(force = true)
        runCurrent()
        assertEquals(1, held.size)

        advanceTimeBy(4_000L)
        runCurrent()
        verify(exactly = 1) { billing.endConnection() }

        held[0].onQueryPurchasesResponse(ok, emptyList())
        assertTrue(
            "una respuesta de la conexión anterior no puede contar como segunda ausencia",
            manager.hasLifetimePro.value
        )
        assertEquals(true, values["play_premium"])
    }

    @Test
    fun `a stale subscription callback from the old connection cannot confirm the absence`() = billingTest {
        val manager = manager()
        manager.handleSubscriptionPurchases(listOf(aiPending()))
        manager.handleSubscriptionPurchases(emptyList())

        // Alterna respuestas inmediatas (INAPP) con callbacks retenidos (SUBS).
        val held = mutableListOf<PurchasesResponseListener>()
        var call = 0
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            call += 1
            val listener = secondArg<PurchasesResponseListener>()
            if (call % 2 == 1) {
                listener.onQueryPurchasesResponse(ok, emptyList())
            } else {
                held += listener
            }
        }

        manager.refreshNow(force = true)
        runCurrent()
        assertEquals(1, held.size)

        // La conexión cambia; el callback retenido pertenece a la anterior.
        manager.onBillingSetupFinished(ok)
        runCurrent()

        held[0].onQueryPurchasesResponse(ok, emptyList())
        assertTrue(
            "un callback de la conexión anterior no cuenta como vacío nuevo",
            manager.hasAiPendingPurchase.value
        )
    }

    @Test
    fun `cancelling a checkout after a skipped retry recovers the purchase state`() = billingTest {
        val manager = manager()
        setField(manager, "purchaseFlowActive", true)
        setField(manager, "purchaseFlowStartedAt", System.currentTimeMillis())

        // Primer vacío: queda pendiente de confirmar. El reintento de 3 s se salta por el checkout.
        queryResponses.addLast(ok to emptyList())
        queryResponses.addLast(ok to emptyList())
        manager.queryPurchases()
        runCurrent()
        assertFalse(manager.isPurchaseStateKnown.value)
        advanceTimeBy(4_000L)
        runCurrent()
        verify(exactly = 0) { billing.endConnection() }
        assertFalse(manager.isPurchaseStateKnown.value)

        // Al cancelar, la consulta relanzada empieza una racha nueva y aún no confirma nada.
        queryResponses.addLast(ok to emptyList())
        queryResponses.addLast(ok to emptyList())
        val canceled = mockk<BillingResult> {
            every { responseCode } returns BillingClient.BillingResponseCode.USER_CANCELED
        }
        manager.onPurchasesUpdated(canceled, null)
        runCurrent()
        assertFalse(
            "la consulta de recuperación no puede reutilizar el vacío anterior",
            manager.isPurchaseStateKnown.value
        )

        // La reconexión programada trae una consulta nueva y entonces sí recupera el botón.
        queryResponses.addLast(ok to emptyList())
        queryResponses.addLast(ok to emptyList())
        advanceTimeBy(4_000L)
        runCurrent()

        assertTrue(manager.isPurchaseStateKnown.value)
        assertTrue(
            premiumBuyVisible(
                hasLifetimePro = manager.hasLifetimePro.value,
                hasStoredLifetimePro = manager.hasStoredLifetimePro.value,
                isPurchaseStateKnown = manager.isPurchaseStateKnown.value,
                isBillingConnecting = manager.isConnecting.value,
                hasPrice = true,
                staticFlow = false
            )
        )
    }

    @Test
    fun `a skipped retry plus a cancel does not revoke a verified purchase`() = billingTest {
        seedVerified()
        val manager = manager()
        assertTrue(manager.hasLifetimePro.value)
        setField(manager, "purchaseFlowActive", true)
        setField(manager, "purchaseFlowStartedAt", System.currentTimeMillis())

        // Primer vacío INAPP: la compra verificada sigue y el reintento se salta por el checkout.
        queryResponses.addLast(ok to emptyList())
        queryResponses.addLast(ok to emptyList())
        manager.queryPurchases()
        runCurrent()
        advanceTimeBy(4_000L)
        runCurrent()
        verify(exactly = 0) { billing.endConnection() }
        assertFalse(manager.isPurchaseStateKnown.value)

        // Cancelar relanza la consulta; el vacío de la misma caché no puede revocar la compra.
        queryResponses.addLast(ok to emptyList())
        queryResponses.addLast(ok to emptyList())
        val canceled = mockk<BillingResult> {
            every { responseCode } returns BillingClient.BillingResponseCode.USER_CANCELED
        }
        manager.onPurchasesUpdated(canceled, null)
        runCurrent()

        assertTrue(
            "un vacío de recuperación no revoca una compra ya verificada",
            manager.hasLifetimePro.value
        )
        assertEquals(true, values["play_premium"])
        assertNotNull(values["signed_grant"])
        assertNull(values["unverified_play_premium_until"])
    }

    @Test
    fun `a stale INAPP PURCHASED after a skipped retry still restores pro`() = billingTest {
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Valid("grant-skip", System.currentTimeMillis() + 86_400_000L, "hash")
        val manager = manager()
        setField(manager, "purchaseFlowActive", true)
        setField(manager, "purchaseFlowStartedAt", System.currentTimeMillis())

        // Primer vacío: queda pendiente de confirmar. El reintento de 3 s se salta por el checkout.
        queryResponses.addLast(ok to emptyList())
        queryResponses.addLast(ok to emptyList())
        manager.queryPurchases()
        runCurrent()
        assertFalse(manager.isPurchaseStateKnown.value)

        val held = mutableListOf<PurchasesResponseListener>()
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            held += secondArg<PurchasesResponseListener>()
        }
        manager.refreshNow(force = true)
        runCurrent()
        assertEquals(1, held.size)

        advanceTimeBy(4_000L)
        runCurrent()
        verify(exactly = 0) { billing.endConnection() }

        // La consulta nació antes del reintento, pero PURCHASED sigue siendo evidencia real.
        held[0].onQueryPurchasesResponse(ok, listOf(purchase("paid-skip")))
        assertTrue(
            "una compra PURCHASED válida no se puede perder porque el reintento se saltó",
            manager.hasLifetimePro.value
        )
        assertTrue(manager.isPurchaseStateKnown.value)
    }

    @Test
    fun `a stale INAPP PURCHASED after a failed reconnect still restores pro`() = billingTest {
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Valid("grant-failed", System.currentTimeMillis() + 86_400_000L, "hash")
        val manager = manager()

        queryResponses.addLast(ok to emptyList())
        queryResponses.addLast(ok to emptyList())
        manager.queryPurchases()
        runCurrent()
        assertFalse(manager.isPurchaseStateKnown.value)

        val held = mutableListOf<PurchasesResponseListener>()
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            held += secondArg<PurchasesResponseListener>()
        }
        manager.refreshNow(force = true)
        runCurrent()
        assertEquals(1, held.size)

        val failed = mockk<BillingResult> {
            every { responseCode } returns BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE
        }
        every { billing.startConnection(any()) } answers {
            billingReady = false
            firstArg<BillingClientStateListener>().onBillingSetupFinished(failed)
        }
        advanceTimeBy(4_000L)
        runCurrent()

        // La reconexión falló y cambió el token; la compra que Play ya devolvió no se pierde.
        held[0].onQueryPurchasesResponse(ok, listOf(purchase("paid-token")))
        assertTrue(
            "una compra PURCHASED válida no se puede perder por el token del reintento",
            manager.hasLifetimePro.value
        )
    }

    @Test
    fun `a stale INAPP PENDING after a skipped retry keeps the checkout blocked`() = billingTest {
        val manager = manager()
        setField(manager, "purchaseFlowActive", true)
        setField(manager, "purchaseFlowStartedAt", System.currentTimeMillis())

        queryResponses.addLast(ok to emptyList())
        queryResponses.addLast(ok to emptyList())
        manager.queryPurchases()
        runCurrent()
        assertFalse(manager.isPurchaseStateKnown.value)

        val held = mutableListOf<PurchasesResponseListener>()
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            held += secondArg<PurchasesResponseListener>()
        }
        manager.refreshNow(force = true)
        runCurrent()
        assertEquals(1, held.size)

        advanceTimeBy(4_000L)
        runCurrent()
        verify(exactly = 0) { billing.endConnection() }

        val pendingPurchase = mockk<Purchase> {
            every { purchaseState } returns Purchase.PurchaseState.PENDING
            every { purchaseToken } returns "paid-pending"
            every { productsList } returns listOf(Purchase.Product(BillingManager.PREMIUM_SKU, 1))
        }
        held[0].onQueryPurchasesResponse(ok, listOf(pendingPurchase))
        assertTrue(
            "una compra PENDING válida no se puede perder porque el reintento se saltó",
            manager.hasPendingPurchase.value
        )

        manager.launchBillingFlow(mockk<Activity>(relaxed = true))
        runCurrent()
        verify(exactly = 0) { billing.launchBillingFlow(any(), any()) }
    }

    @Test
    fun `a stale PURCHASED after a confirmed absence does not regain pro`() = billingTest {
        coEvery { entitlementClient.verifyPurchase(any(), any()) } returns
            EntitlementVerification.Valid("grant-late", System.currentTimeMillis() + 86_400_000L, "hash")
        val manager = manager()

        queryResponses.addLast(ok to emptyList())
        queryResponses.addLast(ok to emptyList())
        manager.queryPurchases()
        runCurrent()
        assertFalse(manager.isPurchaseStateKnown.value)

        val held = mutableListOf<PurchasesResponseListener>()
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            held += secondArg<PurchasesResponseListener>()
        }
        manager.refreshNow(force = true)
        runCurrent()
        assertEquals(1, held.size)

        advanceTimeBy(4_000L)
        runCurrent()
        assertEquals(2, held.size)

        // La consulta nueva confirma la ausencia y revoca; la vieja ya no puede re-conceder.
        held[1].onQueryPurchasesResponse(ok, emptyList())
        assertFalse(manager.hasLifetimePro.value)
        held[0].onQueryPurchasesResponse(ok, listOf(purchase("late-token")))
        assertFalse(
            "una consulta anterior a la revocación no puede recuperar Pro",
            manager.hasLifetimePro.value
        )
    }

    @Test
    fun `a stale subscription PURCHASED still activates the AI subscription`() = billingTest {
        val manager = manager()
        val held = mutableListOf<PurchasesResponseListener>()
        var call = 0
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            call += 1
            val listener = secondArg<PurchasesResponseListener>()
            if (call == 2) {
                held += listener
            } else {
                listener.onQueryPurchasesResponse(ok, emptyList())
            }
        }

        manager.refreshNow(force = true)
        runCurrent()
        assertEquals(1, held.size)

        // La conexión cambia antes de que llegue el callback de la consulta anterior.
        manager.onBillingSetupFinished(ok)
        runCurrent()

        held[0].onQueryPurchasesResponse(
            ok,
            listOf(purchase("ai-old", BillingManager.AI_SUBSCRIPTION_SKU))
        )

        assertTrue(
            "una suscripción PURCHASED de la conexión anterior sigue siendo evidencia real",
            manager.isAiSubscriptionActive.value
        )
        assertEquals("ai-old", manager.aiSubscriptionPurchase.value?.purchaseToken)
    }

    @Test
    fun `a stale subscription PENDING still keeps the AI checkout blocked`() = billingTest {
        val manager = manager()
        val held = mutableListOf<PurchasesResponseListener>()
        var call = 0
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            call += 1
            val listener = secondArg<PurchasesResponseListener>()
            if (call == 2) {
                held += listener
            } else {
                listener.onQueryPurchasesResponse(ok, emptyList())
            }
        }

        manager.refreshNow(force = true)
        runCurrent()
        assertEquals(1, held.size)

        manager.onBillingSetupFinished(ok)
        runCurrent()

        held[0].onQueryPurchasesResponse(ok, listOf(aiPending()))
        assertTrue(
            "una suscripción PENDING de la conexión anterior no puede perder el aviso",
            manager.hasAiPendingPurchase.value
        )

        manager.launchSubscriptionFlow(
            mockk<Activity>(relaxed = true),
            BillingCatalog.AI_BASE_PLAN_MONTHLY
        )
        runCurrent()
        verify(exactly = 0) { billing.launchBillingFlow(any(), any()) }
    }

    @Test
    fun `a duplicate PENDING for an active subscription does not deactivate it`() = billingTest {
        val manager = manager()
        manager.handleSubscriptionPurchases(
            listOf(purchase("ai-token", BillingManager.AI_SUBSCRIPTION_SKU))
        )
        assertTrue(manager.isAiSubscriptionActive.value)

        manager.handleSubscriptionPurchases(listOf(aiPending("ai-token")))

        assertTrue(
            "un PENDING del mismo token no puede retirar una suscripción ya comprada",
            manager.isAiSubscriptionActive.value
        )
        assertFalse(manager.hasAiPendingPurchase.value)
    }

    @Test
    fun `a stale subscription PENDING cannot deactivate a fresh PURCHASED`() = billingTest {
        val manager = manager()
        val held = mutableListOf<PurchasesResponseListener>()
        var call = 0
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            call += 1
            val listener = secondArg<PurchasesResponseListener>()
            if (call == 2) {
                held += listener
            } else {
                listener.onQueryPurchasesResponse(ok, emptyList())
            }
        }

        manager.refreshNow(force = true)
        runCurrent()
        assertEquals(1, held.size)

        // La compra llega antes que la respuesta PENDING de la consulta anterior.
        manager.onPurchasesUpdated(
            ok,
            mutableListOf(purchase("ai-token", BillingManager.AI_SUBSCRIPTION_SKU))
        )
        runCurrent()
        assertTrue(manager.isAiSubscriptionActive.value)

        held[0].onQueryPurchasesResponse(ok, listOf(aiPending("ai-token")))

        assertTrue(
            "un PENDING anterior no puede retirar la IA ya comprada",
            manager.isAiSubscriptionActive.value
        )
        assertFalse(manager.hasAiPendingPurchase.value)
        assertEquals("ai-token", manager.aiSubscriptionPurchase.value?.purchaseToken)
    }

    @Test
    fun `a stale subscription PURCHASED after a confirmed absence does not reactivate AI`() = billingTest {
        val manager = manager()
        manager.handleSubscriptionPurchases(listOf(aiPending()))
        manager.handleSubscriptionPurchases(emptyList())
        assertEquals(1, getField(manager, "aiEmptyQueryStreak"))

        // Retiene una consulta SUBS lanzada antes de la conexión nueva.
        val held = mutableListOf<PurchasesResponseListener>()
        var call = 0
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            call += 1
            val listener = secondArg<PurchasesResponseListener>()
            if (call == 2) {
                held += listener
            } else {
                listener.onQueryPurchasesResponse(ok, emptyList())
            }
        }
        manager.refreshNow(force = true)
        runCurrent()
        assertEquals(1, held.size)

        // La conexión nueva confirma la ausencia y eleva el estado de la suscripción.
        setField(manager, "billingConnectionGeneration", 2L)
        manager.handleSubscriptionPurchases(emptyList(), queryConnection = 2)
        assertFalse(manager.hasAiPendingPurchase.value)
        values.remove("last_ai_sync_at")

        // La consulta anterior trae PURCHASED: no reabre ni renueva la ventana de 7 días.
        held[0].onQueryPurchasesResponse(
            ok,
            listOf(purchase("ai-old", BillingManager.AI_SUBSCRIPTION_SKU))
        )

        assertFalse(
            "una ausencia confirmada no se deshace con una respuesta anterior",
            manager.isAiSubscriptionActive.value
        )
        assertNull(manager.aiSubscriptionPurchase.value)
        assertNull("tampoco renueva la sincronización de IA", values["last_ai_sync_at"])
    }

    @Test
    fun `a stale subscription error does not reset the absence streak`() = billingTest {
        val manager = manager()
        manager.handleSubscriptionPurchases(listOf(aiPending()))
        manager.handleSubscriptionPurchases(emptyList())
        assertEquals(1, getField(manager, "aiEmptyQueryStreak"))

        val held = mutableListOf<PurchasesResponseListener>()
        var call = 0
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            call += 1
            val listener = secondArg<PurchasesResponseListener>()
            if (call == 2) {
                held += listener
            } else {
                listener.onQueryPurchasesResponse(ok, emptyList())
            }
        }
        manager.refreshNow(force = true)
        runCurrent()
        assertEquals(1, held.size)

        setField(manager, "billingConnectionGeneration", 2L)
        val unavailable = mockk<BillingResult> {
            every { responseCode } returns BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE
        }
        held[0].onQueryPurchasesResponse(unavailable, emptyList())

        assertEquals(
            "un error de una conexión anterior no puede retrasar la confirmación",
            1,
            getField(manager, "aiEmptyQueryStreak")
        )
        manager.handleSubscriptionPurchases(emptyList(), queryConnection = 2)
        assertFalse("el vacío de la conexión nueva sí confirma", manager.hasAiPendingPurchase.value)
    }

    @Test
    fun `a stale awaited subscription error does not reset the absence streak`() = billingTest {
        val manager = manager()
        manager.handleSubscriptionPurchases(listOf(aiPending()))
        manager.handleSubscriptionPurchases(emptyList())
        assertEquals(1, getField(manager, "aiEmptyQueryStreak"))

        val held = mutableListOf<PurchasesResponseListener>()
        every { billing.queryPurchasesAsync(any(), any()) } answers {
            held += secondArg<PurchasesResponseListener>()
        }
        val deferred = async { manager.refreshAndAwaitSubscriptionQuery(1_000L) }
        runCurrent()
        assertEquals(1, held.size)

        setField(manager, "billingConnectionGeneration", 2L)
        val unavailable = mockk<BillingResult> {
            every { responseCode } returns BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE
        }
        held[0].onQueryPurchasesResponse(unavailable, emptyList())
        runCurrent()
        val result = deferred.await()

        assertFalse(result.completed)
        assertEquals(
            "el error de la conexión anterior no reinicia la racha",
            1,
            getField(manager, "aiEmptyQueryStreak")
        )
    }

    @Test
    fun `an AI pending purchase is announced as an AI subscription`() = billingTest {
        val manager = manager()
        manager.handleSubscriptionPurchases(listOf(aiPending()))

        val notice = manager.billingNotice.value.orEmpty()
        assertTrue(notice.contains("Suscripción de IA", ignoreCase = true))
        assertFalse(notice.contains("Premium", ignoreCase = true))
    }
}
