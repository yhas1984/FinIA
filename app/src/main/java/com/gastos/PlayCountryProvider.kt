package com.gastos

import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingConfigResponseListener
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.GetBillingConfigParams
import com.android.billingclient.api.PendingPurchasesParams
import com.gastos.extension.runBestEffort
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * País que declara Google Play. Si no hay Play (emulador, sin cuenta, sin red)
 * devuelve null y la app decide por perfil, sin preguntar. Nunca usa Locale ni SIM.
 */
object PlayCountryProvider {

    internal suspend fun <T> safeLookup(block: suspend () -> T?): T? =
        try {
            block()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    suspend fun countryCode(context: Context, timeoutMs: Long = 4_000): String? = safeLookup {
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                val client = BillingClient.newBuilder(context)
                    .setListener { _, _ -> }
                    .enablePendingPurchases(
                        PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
                    )
                    .build()

                var finished = false
                fun finish(code: String?) {
                    if (finished) return
                    finished = true
                    runBestEffort("Close Billing client") { client.endConnection() }
                    if (continuation.isActive) continuation.resume(code)
                }

                continuation.invokeOnCancellation { runBestEffort("Close Billing client") { client.endConnection() } }

                client.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(result: BillingResult) {
                        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                            finish(null)
                            return
                        }
                        client.getBillingConfigAsync(
                            GetBillingConfigParams.newBuilder().build(),
                            object : BillingConfigResponseListener {
                                override fun onBillingConfigResponse(
                                    billingResult: BillingResult,
                                    billingConfig: com.android.billingclient.api.BillingConfig?
                                ) {
                                    finish(
                                        if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                                            billingConfig?.countryCode
                                        } else {
                                            null
                                        }
                                    )
                                }
                            }
                        )
                    }

                    override fun onBillingServiceDisconnected() = finish(null)
                })
            }
        }
    }
}
