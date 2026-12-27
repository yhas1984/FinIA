package com.gastos.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Compatibility boundary for the four existing Jetpack Security stores. Both the master key
 * alias and the on-disk format must survive updates. Callers own their recovery policy.
 */
@Suppress("DEPRECATION")
fun openEncryptedPreferences(context: Context, name: String): SharedPreferences {
    val key = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    return EncryptedSharedPreferences.create(
        context,
        name,
        key,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )
}
