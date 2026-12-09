package com.gastos.domain.account

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Reglas compartidas del entitlement de la sesión IA. Las usan BillingManager, Ajustes,
 * Premium, el chat y las entradas de IA de Inicio para no discrepar con un gate distinto.
 *
 * La caducidad del JWT de sesión (24 h) **no** limita Pro: solo obliga a renovar el token
 * para llamar a los endpoints `/v2/ai`. La vigencia real la marcan `finPeriodoPlay` (fin del
 * periodo pagado que devuelve el servidor) y la frescura de `lastStatusAtMs`. Un reloj hacia
 * atrás (timestamp futuro) nunca concede Pro.
 */
object AiSessionAccess {

    const val CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L

    /** Token verificado, sin relink pendiente y con estado reverificado dentro de 7 días. */
    fun grantsPro(
        session: AccountSessionState,
        accountDeleted: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (accountDeleted || session.needsRelink || session.sessionToken == null) return false
        if (!session.hasActiveShape) return false
        if (playPeriodEnded(session.subscription?.finPeriodoPlay, nowMs)) return false
        val checkedAt = session.lastStatusAtMs ?: return false
        return checkedAt > 0L && checkedAt <= nowMs && nowMs - checkedAt <= CACHE_TTL_MS
    }

    /**
     * La sesión tiene forma de suscripción vigente pero le falta una comprobación fresca
     * (sin timestamp, con más de 7 días o con reloj hacia atrás). La UI debe pedir reconexión,
     * no afirmar «activa y vinculada». Un periodo ya vencido no es «pendiente», es inactivo.
     */
    fun needsReverification(
        session: AccountSessionState,
        accountDeleted: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (accountDeleted || session.needsRelink || session.sessionToken == null) return false
        if (!session.hasActiveShape) return false
        if (playPeriodEnded(session.subscription?.finPeriodoPlay, nowMs)) return false
        val checkedAt = session.lastStatusAtMs
        return checkedAt == null || checkedAt <= 0L || checkedAt > nowMs ||
            nowMs - checkedAt > CACHE_TTL_MS
    }

    /**
     * `finPeriodoPlay` llega como fecha (`yyyy-MM-dd`) o ISO-8601 con zona. Si no se puede
     * interpretar, no se usa como caducidad: el TTL de 7 días sigue siendo la red de seguridad.
     */
    fun playPeriodEnded(raw: String?, nowMs: Long): Boolean {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val end = runCatching {
            when {
                value.length == 10 -> LocalDate.parse(value).plusDays(1)
                    .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() - 1L
                value.contains('T') && (value.endsWith("Z") || value.contains('+') || value.lastIndexOf('-') > 10) ->
                    OffsetDateTime.parse(value).toInstant().toEpochMilli()
                value.contains('T') -> LocalDateTime.parse(value)
                    .toInstant(ZoneOffset.UTC).toEpochMilli()
                else -> LocalDate.parse(value)
                    .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            }
        }.getOrNull() ?: return false
        return nowMs >= end
    }
}

/**
 * Forma de suscripción vigente con independencia de la frescura: activa por estado o la
 * sesión heredada que aún conserva el modo gestionado sin objeto `subscription`.
 */
internal val AccountSessionState.hasActiveShape: Boolean
    get() = hasActiveSubscription ||
        (subscription == null && managedAiEnabled)
