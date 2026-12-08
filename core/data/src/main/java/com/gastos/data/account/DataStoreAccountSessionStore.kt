package com.gastos.data.account

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.domain.account.SubscriptionInfo
import com.gastos.repository.AccountSessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

private val Context.accountSessionDataStore by preferencesDataStore(name = "finai_account_session")

@Singleton
class DataStoreAccountSessionStore @Inject constructor(
    @ApplicationContext private val context: Context
) : AccountSessionStore {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AccountSessionState())
    override val state: StateFlow<AccountSessionState> = _state.asStateFlow()

    init {
        scope.launch {
            val loaded = runCatching { context.accountSessionDataStore.data.first() }.getOrNull()
                ?: return@launch
            _state.value = AccountSessionState(
                sessionToken = loaded[Keys.SESSION_TOKEN],
                sessionExpiresAtMillis = loaded[Keys.SESSION_EXPIRES_AT],
                subscription = loaded.toSubscription(),
                quota = loaded.toQuota(),
                managedAiEnabled = loaded[Keys.MANAGED_ENABLED] ?: false,
                warning = loaded[Keys.WARNING],
                purchaseToken = loaded[Keys.PURCHASE_TOKEN],
                productId = loaded[Keys.PRODUCT_ID],
                basePlanId = loaded[Keys.BASE_PLAN_ID]
            )
        }
    }

    override suspend fun saveVerifiedSubscription(
        sessionToken: String,
        expiresAt: String?,
        subscription: SubscriptionInfo?,
        quota: QuotaSnapshot,
        purchaseToken: String,
        productId: String,
        basePlanId: String?
    ) {
        context.accountSessionDataStore.edit { prefs ->
            prefs[Keys.SESSION_TOKEN] = sessionToken
            val expiry = expiresAt?.let(::parseExpiryMillis)
            if (expiry != null) prefs[Keys.SESSION_EXPIRES_AT] = expiry else prefs.remove(Keys.SESSION_EXPIRES_AT)
            prefs[Keys.PURCHASE_TOKEN] = purchaseToken
            prefs[Keys.PRODUCT_ID] = productId
            basePlanId?.let { prefs[Keys.BASE_PLAN_ID] = it } ?: prefs.remove(Keys.BASE_PLAN_ID)
            prefs.writeSubscription(subscription)
            prefs.writeQuota(quota)
            prefs[Keys.MANAGED_ENABLED] = true
            prefs.remove(Keys.WARNING)
        }
        _state.value = _state.value.copy(
            sessionToken = sessionToken,
            sessionExpiresAtMillis = expiresAt?.let(::parseExpiryMillis),
            subscription = subscription,
            quota = quota,
            managedAiEnabled = true,
            warning = null,
            purchaseToken = purchaseToken,
            productId = productId,
            basePlanId = basePlanId
        )
    }

    override suspend fun updateQuota(quota: QuotaSnapshot?) {
        if (quota == null) return
        context.accountSessionDataStore.edit { it.writeQuota(quota) }
        _state.value = _state.value.copy(quota = mergeQuota(_state.value.quota, quota))
    }

    override suspend fun setSubscription(subscription: SubscriptionInfo?) {
        context.accountSessionDataStore.edit { it.writeSubscription(subscription) }
        _state.value = _state.value.copy(subscription = subscription)
    }

    override suspend fun setManagedEnabled(enabled: Boolean) {
        context.accountSessionDataStore.edit { it[Keys.MANAGED_ENABLED] = enabled }
        _state.value = _state.value.copy(managedAiEnabled = enabled)
    }

    override suspend fun setWarning(message: String?) {
        context.accountSessionDataStore.edit {
            if (message == null) it.remove(Keys.WARNING) else it[Keys.WARNING] = message
        }
        _state.value = _state.value.copy(warning = message)
    }

    override suspend fun clearSession() {
        context.accountSessionDataStore.edit { prefs ->
            prefs.remove(Keys.SESSION_TOKEN)
            prefs.remove(Keys.SESSION_EXPIRES_AT)
            prefs.remove(Keys.PURCHASE_TOKEN)
            prefs.remove(Keys.PRODUCT_ID)
            prefs.remove(Keys.BASE_PLAN_ID)
            prefs.writeSubscription(null)
        }
        _state.value = _state.value.copy(
            sessionToken = null,
            sessionExpiresAtMillis = null,
            subscription = null,
            managedAiEnabled = false,
            purchaseToken = null,
            productId = null,
            basePlanId = null
        )
    }

    override suspend fun clearAll() {
        context.accountSessionDataStore.edit { it.clear() }
        _state.value = AccountSessionState()
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.writeSubscription(
        subscription: SubscriptionInfo?
    ) {
        if (subscription == null) {
            remove(Keys.SUB_PRODUCT_ID)
            remove(Keys.SUB_BASE_PLAN_ID)
            remove(Keys.SUB_ESTADO)
            remove(Keys.SUB_AUTO_RENEW)
            remove(Keys.SUB_FIN_PERIODO)
        } else {
            this[Keys.SUB_PRODUCT_ID] = subscription.productId
            subscription.basePlanId?.let { this[Keys.SUB_BASE_PLAN_ID] = it } ?: remove(Keys.SUB_BASE_PLAN_ID)
            this[Keys.SUB_ESTADO] = subscription.estado
            subscription.autoRenovacion?.let { this[Keys.SUB_AUTO_RENEW] = it } ?: remove(Keys.SUB_AUTO_RENEW)
            subscription.finPeriodoPlay?.let { this[Keys.SUB_FIN_PERIODO] = it } ?: remove(Keys.SUB_FIN_PERIODO)
        }
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.writeQuota(quota: QuotaSnapshot) {
        quota.periodo?.let { this[Keys.QUOTA_PERIODO] = it } ?: remove(Keys.QUOTA_PERIODO)
        quota.escaneosRestantes?.let { this[Keys.QUOTA_SCANS] = it } ?: remove(Keys.QUOTA_SCANS)
        quota.consultasRestantes?.let { this[Keys.QUOTA_QUERIES] = it } ?: remove(Keys.QUOTA_QUERIES)
        this[Keys.QUOTA_AVISO80] = quota.aviso80
        quota.fechaReinicio?.let { this[Keys.QUOTA_RESTART] = it } ?: remove(Keys.QUOTA_RESTART)
    }

    private fun androidx.datastore.preferences.core.Preferences.toSubscription(): SubscriptionInfo? {
        val productId = this[Keys.SUB_PRODUCT_ID] ?: return null
        return SubscriptionInfo(
            productId = productId,
            basePlanId = this[Keys.SUB_BASE_PLAN_ID],
            estado = this[Keys.SUB_ESTADO] ?: "DESCONOCIDA",
            autoRenovacion = this[Keys.SUB_AUTO_RENEW],
            finPeriodoPlay = this[Keys.SUB_FIN_PERIODO]
        )
    }

    private fun androidx.datastore.preferences.core.Preferences.toQuota(): QuotaSnapshot = QuotaSnapshot(
        periodo = this[Keys.QUOTA_PERIODO],
        escaneosRestantes = this[Keys.QUOTA_SCANS],
        consultasRestantes = this[Keys.QUOTA_QUERIES],
        aviso80 = this[Keys.QUOTA_AVISO80] ?: false,
        fechaReinicio = this[Keys.QUOTA_RESTART]
    )

    private fun mergeQuota(old: QuotaSnapshot, new: QuotaSnapshot): QuotaSnapshot = QuotaSnapshot(
        periodo = new.periodo ?: old.periodo,
        escaneosRestantes = new.escaneosRestantes ?: old.escaneosRestantes,
        consultasRestantes = new.consultasRestantes ?: old.consultasRestantes,
        aviso80 = new.aviso80 || old.aviso80,
        fechaReinicio = new.fechaReinicio ?: old.fechaReinicio
    )

    private fun parseExpiryMillis(raw: String): Long? = runCatching {
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.parse(raw.substringBefore('.').substringBefore('Z').substringBefore('+'))?.time
    }.getOrNull()

    private object Keys {
        val SESSION_TOKEN = stringPreferencesKey("session_token")
        val SESSION_EXPIRES_AT = longPreferencesKey("session_expires_at")
        val PURCHASE_TOKEN = stringPreferencesKey("purchase_token")
        val PRODUCT_ID = stringPreferencesKey("product_id")
        val BASE_PLAN_ID = stringPreferencesKey("base_plan_id")
        val MANAGED_ENABLED = booleanPreferencesKey("managed_enabled")
        val WARNING = stringPreferencesKey("warning")
        val SUB_PRODUCT_ID = stringPreferencesKey("sub_product_id")
        val SUB_BASE_PLAN_ID = stringPreferencesKey("sub_base_plan_id")
        val SUB_ESTADO = stringPreferencesKey("sub_estado")
        val SUB_AUTO_RENEW = booleanPreferencesKey("sub_auto_renew")
        val SUB_FIN_PERIODO = stringPreferencesKey("sub_fin_periodo")
        val QUOTA_PERIODO = stringPreferencesKey("quota_periodo")
        val QUOTA_SCANS = intPreferencesKey("quota_scans")
        val QUOTA_QUERIES = intPreferencesKey("quota_queries")
        val QUOTA_AVISO80 = booleanPreferencesKey("quota_aviso80")
        val QUOTA_RESTART = stringPreferencesKey("quota_restart")
    }
}
