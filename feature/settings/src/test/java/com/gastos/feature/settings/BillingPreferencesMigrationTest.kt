package com.gastos.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-3 de la auditoría de seguridad: el estado de Premium y el
 * `purchaseToken` (`ack_token`, `signed_grant`) vivían en
 * `finai_billing.xml` en claro. Deben migrarse al almacén cifrado y el
 * archivo heredado debe desaparecer sin perder la compra si falla la escritura.
 */
class BillingPreferencesMigrationTest {

    private class FailingPrefs : BillingPreferences {
        override fun getBoolean(key: String, default: Boolean) = default
        override fun getString(key: String, default: String?) = default
        override fun getInt(key: String, default: Int) = default
        override fun getLong(key: String, default: Long) = default
        override fun contains(key: String) = false
        override fun putAll(values: Map<String, Any>): Boolean = false
        override fun removeAll(keys: Set<String>): Boolean = false
        override fun clear(): Boolean = false
        override fun snapshot(): Map<String, Any> = emptyMap()
    }

    private fun legacyState() = InMemoryBillingPreferences(
        mapOf(
            "play_premium" to true,
            "signed_grant" to "grant-firmado",
            "grant_subject" to "hash-compra",
            "ack_token" to "purchase-token-123",
            "last_verified_at" to 1_000L
        )
    )

    @Test
    fun `migrates billing state into encrypted storage and removes plaintext`() {
        val legacy = legacyState()
        val encrypted = InMemoryBillingPreferences()

        val migrated = migrateLegacyBillingPreferences(legacy, encrypted)

        assertTrue(migrated)
        assertEquals("purchase-token-123", encrypted.getString("ack_token", null))
        assertEquals("grant-firmado", encrypted.getString("signed_grant", null))
        assertTrue(encrypted.getBoolean("play_premium", false))
        assertTrue("el archivo en claro debe borrarse tras migrar", legacy.snapshot().isEmpty())
    }

    @Test
    fun `keeps legacy values when the encrypted write fails`() {
        val legacy = legacyState()

        val migrated = migrateLegacyBillingPreferences(legacy, FailingPrefs())

        assertFalse(migrated)
        assertEquals("purchase-token-123", legacy.getString("ack_token", null))
        assertEquals(5, legacy.snapshot().size)
    }

    @Test
    fun `encrypted values win over stale legacy values`() {
        val legacy = InMemoryBillingPreferences(mapOf("play_premium" to true))
        val encrypted = InMemoryBillingPreferences(mapOf("play_premium" to false))

        migrateLegacyBillingPreferences(legacy, encrypted)

        assertFalse(encrypted.getBoolean("play_premium", true))
        assertTrue(legacy.snapshot().isEmpty())
    }

    @Test
    fun `the deletion seal survives migration and a later keystore failure`() {
        val legacy = InMemoryBillingPreferences(mapOf(ACCOUNT_DELETED_PREF to true))
        val encrypted = InMemoryBillingPreferences()

        assertTrue(migrateLegacyBillingPreferences(legacy, encrypted))
        assertTrue("el cifrado recibe el sello", encrypted.getBoolean(ACCOUNT_DELETED_PREF, false))
        assertTrue("el heredado conserva el sello tras el clear", legacy.getBoolean(ACCOUNT_DELETED_PREF, false))

        // El Keystore cae después: el fallback se siembra del heredado y sigue sellado.
        val fallback = openBillingPreferences(
            openEncrypted = { throw IllegalStateException("Keystore invalidado") },
            legacy = legacy,
            fallback = ::InMemoryBillingPreferences
        )

        assertTrue(fallback.getBoolean(ACCOUNT_DELETED_PREF, false))
    }

    @Test
    fun `open uses encrypted storage and clears plaintext when the keystore works`() {
        val legacy = legacyState()
        val encrypted = InMemoryBillingPreferences()

        val prefs = openBillingPreferences(
            openEncrypted = { encrypted },
            legacy = legacy,
            fallback = ::InMemoryBillingPreferences
        )

        assertTrue(prefs === encrypted)
        assertEquals("purchase-token-123", prefs.getString("ack_token", null))
        assertTrue(legacy.snapshot().isEmpty())
    }

    @Test
    fun `keystore failure falls back to memory with legacy state and leaves plaintext untouched`() {
        val legacy = legacyState()

        val prefs = openBillingPreferences(
            openEncrypted = { throw IllegalStateException("Keystore invalidado") },
            legacy = legacy,
            fallback = ::InMemoryBillingPreferences
        )

        assertTrue(prefs.getBoolean("play_premium", false))
        assertEquals("purchase-token-123", prefs.getString("ack_token", null))
        assertEquals("si el cifrado falla no se toca el archivo heredado", 5, legacy.snapshot().size)
    }
}
