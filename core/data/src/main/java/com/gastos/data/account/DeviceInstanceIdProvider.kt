package com.gastos.data.account

import androidx.core.content.edit
import android.content.Context
import java.security.MessageDigest
import java.util.UUID

/**
 * Identificador de instalación aleatorio (no hardware, no cuenta) hasheado con SHA-256.
 * Sirve para el límite de dispositivos de `/v2/subscriptions/verify` sin enviar PII.
 */
object DeviceInstanceIdProvider {

    private const val PREFS = com.gastos.storage.UserLocalDataRegistry.DEVICE_INSTANCE_PREFERENCES
    private const val KEY = "device_instance_hash"

    fun get(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY, null)?.let { return it }
        val raw = UUID.randomUUID().toString()
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        prefs.edit { putString(KEY, hash) }
        return hash
    }
}
