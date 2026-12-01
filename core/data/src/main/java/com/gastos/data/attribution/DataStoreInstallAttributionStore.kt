package com.gastos.data.attribution

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gastos.domain.attribution.FinKitCampaign
import com.gastos.domain.attribution.InstallAttribution
import com.gastos.domain.attribution.InstallAttributionStore
import com.gastos.domain.attribution.InstallReferrerGateway
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

private val Context.attributionDataStore: DataStore<Preferences> by preferencesDataStore(name = "finai_attribution")

@Singleton
class DataStoreInstallAttributionStore internal constructor(
    private val dataStore: DataStore<Preferences>
) : InstallAttributionStore {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context.attributionDataStore)

    private val captureMutex = Mutex()

    internal companion object {
        /** Tope de reintentos entre arranques cuando Play no da una respuesta definitiva. */
        const val MAX_ATTEMPTS = 3
    }

    private object Keys {
        val CHECKED = booleanPreferencesKey("install_referrer_checked")
        val ATTEMPTS = intPreferencesKey("install_referrer_attempts")
        val SOURCE = stringPreferencesKey("install_referrer_source")
        val MEDIUM = stringPreferencesKey("install_referrer_medium")
        val CAMPAIGN = stringPreferencesKey("install_referrer_campaign")
        val CONTENT = stringPreferencesKey("install_referrer_content")
        val ORIGIN = stringPreferencesKey("install_referrer_origin")
        val CLICK_SEC = longPreferencesKey("install_referrer_click_sec")
        val INSTALL_BEGIN_SEC = longPreferencesKey("install_referrer_install_begin_sec")
        val IS_FINKIT = booleanPreferencesKey("install_referrer_is_finkit")
    }

    override val attribution: Flow<InstallAttribution?> = dataStore.data.map { prefs ->
        prefs.toInstallAttribution()
    }

    override suspend fun captureOnceIfNeeded(gateway: InstallReferrerGateway): InstallAttribution? =
        captureMutex.withLock {
            val current = dataStore.data.first()
            if (current[Keys.CHECKED] == true) {
                return@withLock current.toInstallAttribution()
            }

            val fetched = runCatching {
                gateway.fetchOnce(InstallReferrerGateway.DEFAULT_TIMEOUT_MS)
            }.getOrNull()

            dataStore.edit { prefs ->
                if (fetched != null) {
                    // Respuesta definitiva: se cierra el one-shot con el dato.
                    prefs[Keys.CHECKED] = true
                    prefs.remove(Keys.ATTEMPTS)
                    fetched.source?.let { prefs[Keys.SOURCE] = it }
                    fetched.medium?.let { prefs[Keys.MEDIUM] = it }
                    prefs[Keys.CAMPAIGN] = fetched.campaign.slug
                    fetched.content?.let { prefs[Keys.CONTENT] = it }
                    fetched.origin?.let { prefs[Keys.ORIGIN] = it }
                    prefs[Keys.CLICK_SEC] = fetched.clickTimestampSeconds
                    prefs[Keys.INSTALL_BEGIN_SEC] = fetched.installBeginTimestampSeconds
                    prefs[Keys.IS_FINKIT] = fetched.isFromFinKitEcosystem
                } else {
                    // null = timeout, SERVICIO no disponible o error transitorio:
                    // se reintenta en el siguiente arranque, con un tope para no
                    // consultar Play en cada apertura para siempre.
                    val attempts = (prefs[Keys.ATTEMPTS] ?: 0) + 1
                    prefs[Keys.ATTEMPTS] = attempts
                    if (attempts >= MAX_ATTEMPTS) {
                        prefs[Keys.CHECKED] = true
                        prefs.remove(Keys.ATTEMPTS)
                    }
                }
            }
            fetched
        }

    private fun Preferences.toInstallAttribution(): InstallAttribution? {
        if (this[Keys.CHECKED] != true) return null
        val campaignSlug = this[Keys.CAMPAIGN] ?: return null
        return InstallAttribution(
            source = this[Keys.SOURCE],
            medium = this[Keys.MEDIUM],
            campaign = FinKitCampaign.fromRaw(campaignSlug),
            content = this[Keys.CONTENT],
            clickTimestampSeconds = this[Keys.CLICK_SEC] ?: 0L,
            installBeginTimestampSeconds = this[Keys.INSTALL_BEGIN_SEC] ?: 0L,
            isFromFinKitEcosystem = this[Keys.IS_FINKIT] ?: false,
            origin = this[Keys.ORIGIN]
        )
    }
}
