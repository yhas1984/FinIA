package com.gastos.feature.backup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-1 de la auditoría de seguridad: si el Keystore o
 * `finai_backup_keys.xml` quedan corruptos, `BackupKeyStore` lanzaba al
 * construirse y el grafo de backup crasheaba en cada arranque.
 */
class BackupKeyStoreRecoveryTest {

    private class FakePrefs(
        private val values: MutableMap<String, Any> = mutableMapOf()
    ) : BackupKeyPrefs {
        override fun contains(key: String): Boolean = values.containsKey(key)
        override fun getString(key: String, default: String?): String? = values[key] as? String ?: default
        override fun getInt(key: String, default: Int): Int = values[key] as? Int ?: default
        override fun putAll(values: Map<String, Any>): Boolean {
            this.values.putAll(values)
            return true
        }
        override fun clear(): Boolean {
            values.clear()
            return true
        }
    }

    @Test
    fun `recovers by recreating the store when the first open is corrupt`() {
        var resets = 0
        var opens = 0
        val healthy = FakePrefs()

        val store = BackupKeyStore(
            openPreferences = {
                opens++
                if (opens == 1) throw IllegalStateException("Keystore invalidado")
                healthy
            },
            resetPreferences = { resets++ }
        )

        assertTrue(resets == 1)
        assertFalse(store.isConfigured())
        // Tras recrear, el flujo vuelve a funcionar y pide reconfigurar la contraseña.
        store.configure("password-segura".toCharArray())
        assertTrue(store.isConfigured())
        assertTrue(store.requireMaterial().dataKey.size == BackupCrypto.KEY_SIZE_BYTES)
    }

    @Test
    fun `does not crash in a loop when the store cannot be recreated`() {
        var opens = 0
        val store = BackupKeyStore(
            openPreferences = {
                opens++
                throw IllegalStateException("Keystore no disponible")
            },
            resetPreferences = { }
        )

        assertTrue(opens == 2)
        assertFalse(store.isConfigured())
        val error = runCatching { store.configure("password-segura".toCharArray()) }.exceptionOrNull()
        assertTrue(error is BackupKeyStoreUnavailableException)
        val readError = runCatching { store.requireMaterial() }.exceptionOrNull()
        assertTrue(readError is BackupKeyStoreUnavailableException)
    }
}
