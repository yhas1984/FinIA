package com.gastos.extension

import android.util.Log
import com.gastos.common.BuildConfig

/**
 * Wrapper seguro de `android.util.Log` que solo imprime en builds de
 * debug. Evita que datos sensibles (montos, emails, API keys, queries de
 * usuario) se filtren a logcat en producción.
 *
 * NUNCA usar `Log.d/Log.v/Log.i` directamente para datos sensibles.
 * Solo `Log.e/Log.w` para errores sin payload.
 *
 * Uso:
 * ```kotlin
 * SafeLog.d(TAG, "Resultado query=$amount")  // solo debug
 * SafeLog.e(TAG, "Error fetching invoices", throwable)  // producción con throwable
 * ```
 */
object SafeLog {
    /** Misma firma que `Log.d` pero solo imprime si `BuildConfig.DEBUG`. */
    fun d(tag: String, message: String) {
        if (BuildConfig.DEBUG) Log.d(tag, message)
    }

    /** Misma firma que `Log.v` pero solo imprime si `BuildConfig.DEBUG`. */
    fun v(tag: String, message: String) {
        if (BuildConfig.DEBUG) Log.v(tag, message)
    }

    /** Misma firma que `Log.i` pero solo imprime si `BuildConfig.DEBUG`. */
    fun i(tag: String, message: String) {
        if (SafeLogPolicy.infoEnabled(BuildConfig.DEBUG)) Log.i(tag, message)
    }

    /**
     * Misma firma que `Log.w`. En release se registra solo el aviso genérico:
     * el mensaje puede llevar metadatos de la consulta del usuario.
     */
    fun w(tag: String, message: String): Int = runCatching {
        Log.w(tag, SafeLogPolicy.warnMessage(message, BuildConfig.DEBUG))
    }.getOrDefault(0)

    /** Incluye la traza completa solo en debug; producción conserva solo el aviso. */
    fun w(tag: String, message: String, throwable: Throwable) {
        try {
            if (BuildConfig.DEBUG) {
                Log.w(tag, message, throwable)
            } else {
                Log.w(tag, SafeLogPolicy.RELEASE_WARNING)
            }
        } catch (_: RuntimeException) {
            // Logging can be unavailable in local tests. Never fail the caller for a log entry.
        }
    }

    /** Misma firma que `Log.e` (siempre imprime, para errores sin payload). */
    fun e(tag: String, message: String): Int = runCatching {
        Log.e(tag, message)
    }.getOrDefault(0)

    /** Incluye la traza completa solo en debug; producción conserva solo el tipo. */
    fun e(tag: String, message: String, throwable: Throwable) {
        try {
            if (BuildConfig.DEBUG) {
                Log.e(tag, message, throwable)
            } else {
                Log.e(tag, "$message (${throwable::class.java.simpleName})")
            }
        } catch (_: RuntimeException) {
            // Logging can be unavailable in local tests. Never fail the caller for a log entry.
        }
    }
}

/** Política pura de log para poder verificarla en JVM sin `android.util.Log`. */
internal object SafeLogPolicy {
    /** Texto genérico que sustituye al mensaje en release para no filtrar payloads. */
    const val RELEASE_WARNING = "aviso"

    fun warnMessage(message: String, isDebug: Boolean): String =
        if (isDebug) message else RELEASE_WARNING

    fun infoEnabled(isDebug: Boolean): Boolean = isDebug
}
