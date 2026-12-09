@file:Suppress("DEPRECATION")

package com.gastos.feature.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.gastos.extension.SafeLog
import java.util.concurrent.ConcurrentHashMap

/**
 * Estado de billing (`play_premium`, `signed_grant`, `ack_token`…) detrás de
 * un almacén cifrado. La implementación Android usa
 * `EncryptedSharedPreferences`; si el Keystore falla, cae a memoria (nunca a
 * texto plano) y la app vuelve a verificar con Play.
 */
internal interface BillingPreferences {
    fun getBoolean(key: String, default: Boolean): Boolean
    fun getString(key: String, default: String?): String?
    fun getInt(key: String, default: Int): Int
    fun getLong(key: String, default: Long): Long
    fun contains(key: String): Boolean
    fun putAll(values: Map<String, Any>): Boolean
    fun removeAll(keys: Set<String>): Boolean
    fun clear(): Boolean
    fun snapshot(): Map<String, Any>
}

internal class SharedPreferencesBillingPreferences(
    private val prefs: SharedPreferences
) : BillingPreferences {
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)

    override fun getString(key: String, default: String?): String? = prefs.getString(key, default)

    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)

    override fun getLong(key: String, default: Long): Long = prefs.getLong(key, default)

    override fun contains(key: String): Boolean = prefs.contains(key)

    override fun putAll(values: Map<String, Any>): Boolean {
        val editor = prefs.edit()
        values.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Boolean -> editor.putBoolean(key, value)
                else -> error("Tipo no soportado en billing: ${value::class.java.simpleName}")
            }
        }
        return editor.commit()
    }

    override fun removeAll(keys: Set<String>): Boolean {
        val editor = prefs.edit()
        keys.forEach(editor::remove)
        return editor.commit()
    }

    override fun clear(): Boolean = prefs.edit().clear().commit()

    override fun snapshot(): Map<String, Any> = prefs.all.mapNotNull { (key, value) ->
        when (value) {
            is String, is Int, is Long, is Boolean -> key to value
            else -> null
        }
    }.toMap()
}

/** Fallback de sesión si el Keystore no deja abrir el almacén cifrado. */
internal class InMemoryBillingPreferences(
    initial: Map<String, Any> = emptyMap()
) : BillingPreferences {
    private val values = ConcurrentHashMap<String, Any>(initial)

    override fun getBoolean(key: String, default: Boolean): Boolean = values[key] as? Boolean ?: default

    override fun getString(key: String, default: String?): String? = values[key] as? String ?: default

    override fun getInt(key: String, default: Int): Int = values[key] as? Int ?: default

    override fun getLong(key: String, default: Long): Long = values[key] as? Long ?: default

    override fun contains(key: String): Boolean = values.containsKey(key)

    override fun putAll(values: Map<String, Any>): Boolean {
        this.values.putAll(values)
        return true
    }

    override fun removeAll(keys: Set<String>): Boolean {
        keys.forEach(values::remove)
        return true
    }

    override fun clear(): Boolean {
        values.clear()
        return true
    }

    override fun snapshot(): Map<String, Any> = values.toMap()
}

internal const val LEGACY_BILLING_PREFS = "finai_billing"
internal const val ENCRYPTED_BILLING_PREFS = "finai_billing_secure"

/**
 * Sello local de cuenta eliminada. Vive en ambos almacenes y debe sobrevivir a la
 * migración: si el Keystore falla más adelante, el fallback en memoria se siembra
 * desde el heredado y necesita seguir leyendo el sello.
 */
internal const val ACCOUNT_DELETED_PREF = "account_deleted"

private const val TAG = "BillingPreferences"

internal fun createEncryptedBillingPreferences(context: Context): BillingPreferences {
    val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    return SharedPreferencesBillingPreferences(
        EncryptedSharedPreferences.create(
            context,
            ENCRYPTED_BILLING_PREFS,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    )
}

/**
 * Abre el almacén cifrado y migra el `finai_billing.xml` heredado. Si el
 * cifrado no se puede abrir, usa memoria sembrada con los valores heredados:
 * la app conserva el estado de la sesión pero no escribe tokens en claro.
 */
internal fun openBillingPreferences(
    openEncrypted: () -> BillingPreferences,
    legacy: BillingPreferences,
    fallback: (Map<String, Any>) -> BillingPreferences
): BillingPreferences {
    val encrypted = try {
        openEncrypted()
    } catch (error: Exception) {
        SafeLog.w(TAG, "Almacén cifrado de billing no disponible; se usa memoria", error)
        return fallback(legacy.snapshot())
    }
    migrateLegacyBillingPreferences(legacy, encrypted)
    return encrypted
}

/**
 * Copia las claves heredadas que falten y solo borra el archivo en claro
 * cuando la escritura cifrada ha ido bien. Un fallo de escritura conserva el
 * original: no se pierde el estado de compra.
 *
 * El sello de cuenta eliminada se conserva además en el almacén heredado: si
 * el Keystore falla después de migrar, el fallback en memoria se siembra desde
 * ese archivo y debe seguir sellado.
 */
internal fun migrateLegacyBillingPreferences(
    legacy: BillingPreferences,
    target: BillingPreferences
): Boolean {
    val legacyValues = legacy.snapshot()
    if (legacyValues.isEmpty()) return true
    val sealed = legacyValues[ACCOUNT_DELETED_PREF] == true
    val pending = legacyValues.filterKeys { !target.contains(it) }
    if (pending.isNotEmpty() && !target.putAll(pending)) return false
    if (sealed && !target.putAll(mapOf(ACCOUNT_DELETED_PREF to true))) return false
    if (!legacy.clear()) return false
    if (sealed && !legacy.putAll(mapOf(ACCOUNT_DELETED_PREF to true))) return false
    return true
}

/** Borra el almacén cifrado y el archivo heredado en claro; intenta ambos aunque uno falle. */
internal fun clearBillingState(prefs: BillingPreferences, legacy: BillingPreferences): Boolean {
    val encryptedCleared = runCatching { prefs.clear() }.getOrDefault(false)
    val legacyCleared = runCatching { legacy.clear() }.getOrDefault(false)
    return encryptedCleared && legacyCleared
}

/** Borra el archivo cifrado si el Keystore cayó y la sesión vive solo en memoria. */
internal fun deleteEncryptedBillingPreferences(context: android.content.Context): Boolean {
    val file = java.io.File(context.dataDir, "shared_prefs/$ENCRYPTED_BILLING_PREFS.xml")
    if (!file.exists()) return true
    return runCatching { context.deleteSharedPreferences(ENCRYPTED_BILLING_PREFS) }.getOrDefault(false)
}
