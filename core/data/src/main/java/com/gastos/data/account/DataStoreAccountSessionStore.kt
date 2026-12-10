package com.gastos.data.account

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.QuotaSnapshot
import com.gastos.domain.account.SubscriptionInfo
import com.gastos.repository.AccountSessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

private const val ENCRYPTED_ACCOUNT_PREFS = "finai_account_session_secure"

/**
 * Migración conservadora de una sesión guardada por un build anterior a `last_status_at`.
 * Si el token sigue vigente y la sesión tiene forma activa, se siembra `lastStatusAt = now`
 * una sola vez para dar la ventana de gracia de 7 días. No se dispara Pro de golpe: el
 * servidor sigue siendo quien confirma el estado en la siguiente conexión.
 */
internal fun seedLegacyStatusTimestamp(
    session: AccountSessionState,
    nowMs: Long
): AccountSessionState {
    if (session.sessionToken == null || session.needsRelink || session.lastStatusAtMs != null) {
        return session
    }
    val expiresAt = session.sessionExpiresAtMillis
    if (expiresAt != null && expiresAt <= nowMs) return session
    val activeShape = session.hasActiveSubscription ||
        (session.subscription == null && session.managedAiEnabled)
    if (!activeShape) return session
    return session.copy(lastStatusAtMs = nowMs)
}

/**
 * Sesión IA cifrada con EncryptedSharedPreferences/Keystore. Nunca persiste el
 * `purchase_token`: Play Billing lo conserva y [com.gastos.repository.AccountPurchaseProvider]
 * lo entrega en memoria. Si el Keystore no abre, la sesión vive solo en memoria para no
 * escribir bearer tokens en claro.
 */
@Singleton
class DataStoreAccountSessionStore @Inject constructor(
    @ApplicationContext context: Context
) : AccountSessionStore {

    private val prefs: SharedPreferences? = runCatching { openEncrypted(context) }.getOrNull()
    private val _state: MutableStateFlow<AccountSessionState>

    init {
        // Borra la copia en claro de versiones intermedias de la PR (nunca llegó a release).
        runCatching {
            java.io.File(context.filesDir, "datastore/finai_account_session.preferences_pb").delete()
        }
        val loaded = prefs?.toState() ?: AccountSessionState()
        val migrated = seedLegacyStatusTimestamp(loaded, System.currentTimeMillis())
        _state = MutableStateFlow(migrated)
        if (migrated != loaded) {
            edit { it.putLong(Keys.LAST_STATUS_AT, migrated.lastStatusAtMs!!) }
        }
    }
    override val state: StateFlow<AccountSessionState> = _state.asStateFlow()

    override suspend fun saveVerifiedSubscription(
        sessionToken: String,
        expiresAt: String?,
        subscription: SubscriptionInfo?,
        quota: QuotaSnapshot,
        productId: String,
        basePlanId: String?
    ) {
        val expiry = expiresAt?.let(::parseExpiryMillis)
        val resolvedPlan = subscription?.basePlanId ?: basePlanId
        val nowMs = System.currentTimeMillis()
        edit { prefs ->
            prefs.putString(Keys.SESSION_TOKEN, sessionToken)
            if (expiry != null) prefs.putLong(Keys.SESSION_EXPIRES_AT, expiry) else prefs.remove(Keys.SESSION_EXPIRES_AT)
            prefs.writeSubscription(subscription)
            prefs.writeQuota(quota)
            prefs.putLong(Keys.LAST_STATUS_AT, nowMs)
            prefs.putBoolean(Keys.MANAGED_ENABLED, true)
            prefs.putBoolean(Keys.NEEDS_RELINK, false)
            prefs.putBoolean(Keys.DEVICE_UNLINKED, false)
            prefs.remove(Keys.WARNING)
            // Solo se guarda el plan ya resuelto; el purchase_token no se persiste.
            if (resolvedPlan != null) prefs.putString(Keys.BASE_PLAN_ID, resolvedPlan) else prefs.remove(Keys.BASE_PLAN_ID)
        }
        _state.value = _state.value.copy(
            sessionToken = sessionToken,
            sessionExpiresAtMillis = expiry,
            subscription = subscription,
            quota = mergeQuota(_state.value.quota, quota),
            managedAiEnabled = true,
            needsRelink = false,
            deviceUnlinked = false,
            warning = null,
            lastStatusAtMs = nowMs
        )
    }

    override suspend fun updateQuota(quota: QuotaSnapshot?) {
        if (quota == null) return
        val old = _state.value.quota
        val merged = mergeQuota(old, quota)
        edit { it.writeQuota(merged) }
        _state.value = _state.value.copy(quota = merged)
        if (!merged.aviso80) edit { it.remove(Keys.WARNING) }
        if (!merged.aviso80 && _state.value.warning != null) {
            _state.value = _state.value.copy(warning = null)
        }
    }

    override suspend fun setSubscription(subscription: SubscriptionInfo?) {
        edit { it.writeSubscription(subscription) }
        _state.value = _state.value.copy(subscription = subscription)
    }

    override suspend fun markStatusChecked(atMs: Long) {
        edit { it.putLong(Keys.LAST_STATUS_AT, atMs) }
        _state.value = _state.value.copy(lastStatusAtMs = atMs)
    }

    override suspend fun setManagedEnabled(enabled: Boolean) {
        edit { it.putBoolean(Keys.MANAGED_ENABLED, enabled) }
        _state.value = _state.value.copy(managedAiEnabled = enabled)
    }

    override suspend fun setNeedsRelink(enabled: Boolean) {
        edit { it.putBoolean(Keys.NEEDS_RELINK, enabled) }
        _state.value = _state.value.copy(needsRelink = enabled)
    }

    override suspend fun setDeviceUnlinked(unlinked: Boolean) {
        edit { it.putBoolean(Keys.DEVICE_UNLINKED, unlinked) }
        _state.value = _state.value.copy(deviceUnlinked = unlinked)
    }

    override suspend fun setWarning(message: String?) {
        edit { if (message == null) it.remove(Keys.WARNING) else it.putString(Keys.WARNING, message) }
        _state.value = _state.value.copy(warning = message)
    }

    override suspend fun clearSession() = clearAll()

    override suspend fun clearAll() {
        edit { it.clear() }
        _state.value = AccountSessionState()
    }

    private fun edit(block: (SharedPreferences.Editor) -> Unit) {
        val preferences = prefs ?: return
        val editor = preferences.edit()
        block(editor)
        editor.apply()
    }

    private fun SharedPreferences.toState(): AccountSessionState = AccountSessionState(
        sessionToken = getString(Keys.SESSION_TOKEN, null),
        sessionExpiresAtMillis = getLong(Keys.SESSION_EXPIRES_AT, 0L).takeIf { it > 0L },
        subscription = toSubscription(),
        quota = toQuota(),
        managedAiEnabled = getBoolean(Keys.MANAGED_ENABLED, false),
        needsRelink = getBoolean(Keys.NEEDS_RELINK, false),
        deviceUnlinked = getBoolean(Keys.DEVICE_UNLINKED, false),
        warning = getString(Keys.WARNING, null),
        lastStatusAtMs = getLong(Keys.LAST_STATUS_AT, 0L).takeIf { it > 0L }
    )

    private fun SharedPreferences.Editor.writeSubscription(subscription: SubscriptionInfo?) {
        if (subscription == null) {
            remove(Keys.SUB_PRODUCT_ID)
            remove(Keys.SUB_BASE_PLAN_ID)
            remove(Keys.SUB_ESTADO)
            remove(Keys.SUB_AUTO_RENEW)
            remove(Keys.SUB_FIN_PERIODO)
        } else {
            putString(Keys.SUB_PRODUCT_ID, subscription.productId)
            if (subscription.basePlanId != null) putString(Keys.SUB_BASE_PLAN_ID, subscription.basePlanId) else remove(Keys.SUB_BASE_PLAN_ID)
            putString(Keys.SUB_ESTADO, subscription.estado)
            val autoRenew = subscription.autoRenovacion
            if (autoRenew != null) putBoolean(Keys.SUB_AUTO_RENEW, autoRenew) else remove(Keys.SUB_AUTO_RENEW)
            if (subscription.finPeriodoPlay != null) putString(Keys.SUB_FIN_PERIODO, subscription.finPeriodoPlay) else remove(Keys.SUB_FIN_PERIODO)
        }
    }

    private fun SharedPreferences.Editor.writeQuota(quota: QuotaSnapshot) {
        if (quota.periodo != null) putString(Keys.QUOTA_PERIODO, quota.periodo) else remove(Keys.QUOTA_PERIODO)
        val scans = quota.escaneosRestantes
        if (scans != null) putInt(Keys.QUOTA_SCANS, scans) else remove(Keys.QUOTA_SCANS)
        val queries = quota.consultasRestantes
        if (queries != null) putInt(Keys.QUOTA_QUERIES, queries) else remove(Keys.QUOTA_QUERIES)
        putBoolean(Keys.QUOTA_AVISO80, quota.aviso80)
        if (quota.fechaReinicio != null) putString(Keys.QUOTA_RESTART, quota.fechaReinicio) else remove(Keys.QUOTA_RESTART)
    }

    private fun SharedPreferences.toSubscription(): SubscriptionInfo? {
        val productId = getString(Keys.SUB_PRODUCT_ID, null) ?: return null
        return SubscriptionInfo(
            productId = productId,
            basePlanId = getString(Keys.SUB_BASE_PLAN_ID, null),
            estado = getString(Keys.SUB_ESTADO, null) ?: "DESCONOCIDA",
            autoRenovacion = if (contains(Keys.SUB_AUTO_RENEW)) getBoolean(Keys.SUB_AUTO_RENEW, false) else null,
            finPeriodoPlay = getString(Keys.SUB_FIN_PERIODO, null)
        )
    }

    private fun SharedPreferences.toQuota(): QuotaSnapshot = QuotaSnapshot(
        periodo = getString(Keys.QUOTA_PERIODO, null),
        escaneosRestantes = if (contains(Keys.QUOTA_SCANS)) getInt(Keys.QUOTA_SCANS, 0) else null,
        consultasRestantes = if (contains(Keys.QUOTA_QUERIES)) getInt(Keys.QUOTA_QUERIES, 0) else null,
        aviso80 = getBoolean(Keys.QUOTA_AVISO80, false),
        fechaReinicio = getString(Keys.QUOTA_RESTART, null)
    )

    /** Si cambia el periodo, el aviso del 80 % anterior no se arrastra. */
    private fun mergeQuota(old: QuotaSnapshot, new: QuotaSnapshot): QuotaSnapshot {
        val newPeriod = new.periodo != null && new.periodo != old.periodo
        return QuotaSnapshot(
            periodo = new.periodo ?: old.periodo,
            escaneosRestantes = new.escaneosRestantes ?: old.escaneosRestantes,
            consultasRestantes = new.consultasRestantes ?: old.consultasRestantes,
            aviso80 = if (newPeriod) new.aviso80 else new.aviso80 || old.aviso80,
            fechaReinicio = new.fechaReinicio ?: old.fechaReinicio
        )
    }

    private fun openEncrypted(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            ENCRYPTED_ACCOUNT_PREFS,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun parseExpiryMillis(raw: String): Long? = runCatching {
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.parse(raw.substringBefore('.').substringBefore('Z').substringBefore('+'))?.time
    }.getOrNull()

    private object Keys {
        const val SESSION_TOKEN = "session_token"
        const val SESSION_EXPIRES_AT = "session_expires_at"
        const val BASE_PLAN_ID = "base_plan_id"
        const val MANAGED_ENABLED = "managed_enabled"
        const val NEEDS_RELINK = "needs_relink"
        const val DEVICE_UNLINKED = "device_unlinked"
        const val WARNING = "warning"
        const val LAST_STATUS_AT = "last_status_at"
        const val SUB_PRODUCT_ID = "sub_product_id"
        const val SUB_BASE_PLAN_ID = "sub_base_plan_id"
        const val SUB_ESTADO = "sub_estado"
        const val SUB_AUTO_RENEW = "sub_auto_renew"
        const val SUB_FIN_PERIODO = "sub_fin_periodo"
        const val QUOTA_PERIODO = "quota_periodo"
        const val QUOTA_SCANS = "quota_scans"
        const val QUOTA_QUERIES = "quota_queries"
        const val QUOTA_AVISO80 = "quota_aviso80"
        const val QUOTA_RESTART = "quota_restart"
    }
}
