package com.gastos.repository

import com.gastos.domain.account.AccountSessionState
import com.gastos.domain.account.QuotaSnapshot
import kotlinx.coroutines.flow.StateFlow

/**
 * Acceso a la sesión de IA gestionada (`session_token`) y a su cuota. La implementación
 * refresca en silencio contra `/v2/subscriptions/verify` cuando el token caduca.
 */
interface AiSessionProvider {

    val state: StateFlow<AccountSessionState>

    /** Devuelve un token válido o null si no hay cuenta/suscripción/red. */
    suspend fun sessionToken(forceRefresh: Boolean = false): String?

    suspend fun recordQuota(quota: QuotaSnapshot?)

    /** 429 CUOTA_AGOTADA o 403 SIN_SUSCRIPCION: degrada a manual/BYOK sin borrar datos. */
    suspend fun disableManaged(reason: String, needsRelink: Boolean)

    /**
     * 403 DISPOSITIVO_NO_VINCULADO: la suscripción sigue en la cuenta, pero este móvil perdió
     * el slot. Se distingue de la inactividad real para ofrecer una recuperación explícita.
     */
    suspend fun markDeviceUnlinked() = disableManaged(
        "Este móvil ya no está entre los 3 vinculados a tu IA. Recupéralo para volver a usarla.",
        needsRelink = true
    )

    suspend fun enableManaged()
}
