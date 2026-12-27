package com.gastos.data.attribution

import android.content.Context
import com.android.installreferrer.api.InstallReferrerClient
import com.android.installreferrer.api.InstallReferrerStateListener
import com.gastos.domain.attribution.InstallAttribution
import com.gastos.domain.attribution.InstallReferrerGateway
import com.gastos.domain.attribution.InstallReferrerParser
import com.gastos.extension.runBestEffort
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

@Singleton
class PlayInstallReferrerGateway @Inject constructor(
    @ApplicationContext private val appContext: Context
) : InstallReferrerGateway {

    override suspend fun fetchOnce(timeoutMs: Long): InstallAttribution? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val client = runCatching {
                    InstallReferrerClient.newBuilder(appContext).build()
                }.getOrElse {
                    if (cont.isActive) cont.resume(null)
                    return@suspendCancellableCoroutine
                }

                cont.invokeOnCancellation { runBestEffort("Close install referrer") { client.endConnection() } }

                runCatching {
                    client.startConnection(object : InstallReferrerStateListener {
                        override fun onInstallReferrerSetupFinished(responseCode: Int) {
                            val result = if (responseCode == InstallReferrerClient.InstallReferrerResponse.OK) {
                                runCatching {
                                    val details = client.installReferrer
                                    InstallReferrerParser.parse(
                                        rawReferrer = details.installReferrer,
                                        clickTimestampSeconds = details.referrerClickTimestampSeconds,
                                        installBeginTimestampSeconds = details.installBeginTimestampSeconds
                                    )
                                }.getOrNull()
                            } else {
                                null
                            }
                            runBestEffort("Close install referrer") { client.endConnection() }
                            if (cont.isActive) cont.resume(result)
                        }

                        override fun onInstallReferrerServiceDisconnected() {
                            runBestEffort("Close install referrer") { client.endConnection() }
                            if (cont.isActive) cont.resume(null)
                        }
                    })
                }.onFailure {
                    runBestEffort("Close install referrer") { client.endConnection() }
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
}
