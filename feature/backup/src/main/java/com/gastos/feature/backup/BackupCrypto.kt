@file:Suppress("DEPRECATION")

package com.gastos.feature.backup

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.gastos.extension.SafeLog
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

internal data class BackupKeyMaterial(
    val dataKey: ByteArray,
    val salt: ByteArray,
    val keyIv: ByteArray,
    val wrappedKey: ByteArray,
    val iterations: Int
)

@OptIn(ExperimentalEncodingApi::class)
internal object BackupCrypto {
    const val KEY_SIZE_BYTES = 32
    const val IV_SIZE_BYTES = 12
    const val DEFAULT_KDF_ITERATIONS = 310_000

    private val random = SecureRandom()

    fun createKeyMaterial(password: CharArray): BackupKeyMaterial {
        require(password.size >= 8) { "La contraseña debe tener al menos 8 caracteres." }
        val dataKey = randomBytes(KEY_SIZE_BYTES)
        val salt = randomBytes(16)
        val keyIv = randomBytes(IV_SIZE_BYTES)
        val passwordKey = derivePasswordKey(password, salt, DEFAULT_KDF_ITERATIONS)
        val wrappedKey = crypt(Cipher.ENCRYPT_MODE, passwordKey, keyIv, dataKey)
        return BackupKeyMaterial(dataKey, salt, keyIv, wrappedKey, DEFAULT_KDF_ITERATIONS)
    }

    fun unwrapDataKey(header: EncryptedBackupHeader, password: CharArray): ByteArray {
        require(password.size >= 8) { "La contraseña debe tener al menos 8 caracteres." }
        val passwordKey = derivePasswordKey(
            password = password,
            salt = decode(header.salt),
            iterations = header.kdfIterations
        )
        return try {
            crypt(
                mode = Cipher.DECRYPT_MODE,
                key = passwordKey,
                iv = decode(header.keyIv),
                value = decode(header.wrappedKey)
            )
        } catch (_: Exception) {
            throw IllegalArgumentException("Contraseña de recuperación incorrecta o backup dañado.")
        }
    }

    fun encryptionCipher(dataKey: ByteArray, iv: ByteArray, authenticatedData: ByteArray? = null): Cipher =
        cipher(Cipher.ENCRYPT_MODE, dataKey, iv).apply {
            authenticatedData?.let(::updateAAD)
        }

    fun decryptionCipher(dataKey: ByteArray, iv: ByteArray, authenticatedData: ByteArray? = null): Cipher =
        cipher(Cipher.DECRYPT_MODE, dataKey, iv).apply {
            authenticatedData?.let(::updateAAD)
        }

    fun randomIv(): ByteArray = randomBytes(IV_SIZE_BYTES)

    fun encode(value: ByteArray): String = Base64.encode(value)

    fun decode(value: String): ByteArray = Base64.decode(value)

    private fun derivePasswordKey(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        require(iterations in 100_000..2_000_000) { "Parámetros de cifrado no válidos." }
        val spec = PBEKeySpec(password, salt, iterations, KEY_SIZE_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun crypt(mode: Int, key: ByteArray, iv: ByteArray, value: ByteArray): ByteArray =
        cipher(mode, key, iv).doFinal(value)

    private fun cipher(mode: Int, key: ByteArray, iv: ByteArray): Cipher {
        require(key.size == KEY_SIZE_BYTES) { "Clave de backup no válida." }
        require(iv.size == IV_SIZE_BYTES) { "Vector de cifrado no válido." }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        }
    }

    private fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)
}

/** Seam mínimo sobre `SharedPreferences` para poder probar la recuperación en JVM. */
internal interface BackupKeyPrefs {
    fun contains(key: String): Boolean
    fun getString(key: String, default: String?): String?
    fun getInt(key: String, default: Int): Int
    fun putAll(values: Map<String, Any>): Boolean
    fun clear(): Boolean
}

private class SharedPreferencesBackupKeyPrefs(
    private val prefs: android.content.SharedPreferences
) : BackupKeyPrefs {
    override fun contains(key: String): Boolean = prefs.contains(key)

    override fun getString(key: String, default: String?): String? = prefs.getString(key, default)

    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)

    override fun putAll(values: Map<String, Any>): Boolean {
        val editor = prefs.edit()
        values.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Int -> editor.putInt(key, value)
                else -> error("Tipo no soportado en claves de backup: ${value::class.java.simpleName}")
            }
        }
        return editor.commit()
    }

    override fun clear(): Boolean = prefs.edit().clear().commit()
}

internal fun openEncryptedBackupKeyPrefs(context: Context): BackupKeyPrefs {
    val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    return SharedPreferencesBackupKeyPrefs(
        EncryptedSharedPreferences.create(
            context,
            BackupKeyStore.PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    )
}

/** El almacén cifrado no se pudo abrir ni recrear; el flujo se corta con un mensaje, no con un crash. */
class BackupKeyStoreUnavailableException(message: String) : IllegalStateException(message)

/**
 * Abre el almacén cifrado y, si está corrupto (Keystore invalidado tras
 * restauración/cambio de bloqueo), lo borra y lo recrea una vez. Si tampoco
 * así se puede abrir, devuelve `null`: el flujo se corta con un mensaje claro
 * en vez de crashear en cada arranque.
 */
internal fun openBackupKeyPrefs(
    openPreferences: () -> BackupKeyPrefs,
    resetPreferences: () -> Unit
): BackupKeyPrefs? = try {
    openPreferences()
} catch (first: Exception) {
    SafeLog.w(TAG, "Almacén de claves de backup corrupto; se recrea", first)
    runCatching(resetPreferences)
    try {
        openPreferences()
    } catch (second: Exception) {
        SafeLog.w(TAG, "No se pudo recrear el almacén de claves de backup", second)
        null
    }
}

private const val TAG = "BackupKeyStore"

@Singleton
class BackupKeyStore internal constructor(
    openPreferences: () -> BackupKeyPrefs,
    private val resetPreferences: () -> Unit
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        openPreferences = { openEncryptedBackupKeyPrefs(context) },
        resetPreferences = { context.deleteSharedPreferences(PREFS_NAME) }
    )

    private val prefs: BackupKeyPrefs? = openBackupKeyPrefs(openPreferences, resetPreferences)

    internal fun isConfigured(): Boolean = prefs?.contains(KEY_DATA_KEY) == true

    internal fun configure(password: CharArray): BackupKeyMaterial {
        requirePrefs()
        val material = BackupCrypto.createKeyMaterial(password)
        save(material)
        return material
    }

    internal fun requireMaterial(): BackupKeyMaterial {
        val store = requirePrefs()
        return try {
            readMaterial(store)
        } catch (error: BackupKeyStoreUnavailableException) {
            throw error
        } catch (error: Exception) {
            SafeLog.w(TAG, "Lectura de claves de backup falló; se resetea", error)
            runCatching(resetPreferences)
            throw unavailable()
        }
    }

    private fun readMaterial(store: BackupKeyPrefs): BackupKeyMaterial {
        val dataKey = store.getString(KEY_DATA_KEY, null)?.let(BackupCrypto::decode)
            ?: throw IllegalStateException("Configura una contraseña de recuperación primero.")
        val salt = store.getString(KEY_SALT, null)?.let(BackupCrypto::decode)
            ?: throw IllegalStateException("Configuración de backup incompleta.")
        val keyIv = store.getString(KEY_KEY_IV, null)?.let(BackupCrypto::decode)
            ?: throw IllegalStateException("Configuración de backup incompleta.")
        val wrappedKey = store.getString(KEY_WRAPPED_KEY, null)?.let(BackupCrypto::decode)
            ?: throw IllegalStateException("Configuración de backup incompleta.")
        val iterations = store.getInt(KEY_ITERATIONS, BackupCrypto.DEFAULT_KDF_ITERATIONS)
        return BackupKeyMaterial(dataKey, salt, keyIv, wrappedKey, iterations)
    }

    private fun requirePrefs(): BackupKeyPrefs = prefs ?: throw unavailable()

    private fun unavailable() = BackupKeyStoreUnavailableException(
        "No se pudo acceder al almacén seguro de claves. Reinicia la app; si el problema continúa, vuelve a configurar la contraseña de recuperación."
    )

    internal fun remember(header: EncryptedBackupHeader, dataKey: ByteArray) {
        save(
            BackupKeyMaterial(
                dataKey = dataKey,
                salt = BackupCrypto.decode(header.salt),
                keyIv = BackupCrypto.decode(header.keyIv),
                wrappedKey = BackupCrypto.decode(header.wrappedKey),
                iterations = header.kdfIterations
            )
        )
    }

    internal fun clear() {
        check(requirePrefs().clear()) { "No se pudo limpiar la clave de backup." }
    }

    private fun save(material: BackupKeyMaterial) {
        check(
            requirePrefs().putAll(
                mapOf(
                    KEY_DATA_KEY to BackupCrypto.encode(material.dataKey),
                    KEY_SALT to BackupCrypto.encode(material.salt),
                    KEY_KEY_IV to BackupCrypto.encode(material.keyIv),
                    KEY_WRAPPED_KEY to BackupCrypto.encode(material.wrappedKey),
                    KEY_ITERATIONS to material.iterations
                )
            )
        ) { "No se pudo guardar la clave de backup." }
    }

    internal companion object {
        const val PREFS_NAME = "finai_backup_keys"
        const val KEY_DATA_KEY = "data_key"
        const val KEY_SALT = "salt"
        const val KEY_KEY_IV = "key_iv"
        const val KEY_WRAPPED_KEY = "wrapped_key"
        const val KEY_ITERATIONS = "iterations"
    }
}
