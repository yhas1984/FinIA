package com.gastos.domain.attribution

import kotlinx.coroutines.flow.Flow
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Campañas canónicas del embudo X (@FinKitAutonomo) -> finkit.eu -> Google Play -> FinAI.
 * Allowlist cerrada: cualquier valor desconocido o malformado se mapea a [UNKNOWN].
 */
enum class FinKitCampaign(val slug: String) {
    CUANTO_ME_QUEDA("cuanto_me_queda"),
    CUOTA_AUTONOMOS("cuota_autonomos"),
    IRPF_AUTONOMOS("irpf_autonomos"),
    IVA("iva"),
    MODULOS_2027("modulos_2027"),
    AYUDAS_AUTONOMOS("ayudas_autonomos"),
    NOVEDADES("novedades"),
    HOME("home"),
    UNKNOWN("unknown");

    val isAutonomoCalculator: Boolean
        get() = this == CUANTO_ME_QUEDA ||
            this == CUOTA_AUTONOMOS ||
            this == IRPF_AUTONOMOS ||
            this == IVA ||
            this == MODULOS_2027 ||
            this == AYUDAS_AUTONOMOS

    companion object {
        fun fromRaw(value: String?): FinKitCampaign {
            val normalized = value?.trim()?.lowercase() ?: return UNKNOWN
            return entries.firstOrNull { it.slug == normalized } ?: UNKNOWN
        }
    }
}

data class InstallAttribution(
    val source: String?,
    val medium: String?,
    val campaign: FinKitCampaign,
    val content: String?,
    val clickTimestampSeconds: Long,
    val installBeginTimestampSeconds: Long,
    val isFromFinKitEcosystem: Boolean
)

/**
 * Parser puro sin dependencias de Android/red para validar `installReferrer` con allowlist cerrada.
 */
object InstallReferrerParser {

    private val SAFE_TOKEN = Regex("^[a-z0-9_-]{1,48}$")
    private val ALLOWED_SOURCES = setOf("finkit", "x")
    private val ALLOWED_MEDIUMS = setOf("finkit_web", "web", "social")

    fun parse(
        rawReferrer: String?,
        clickTimestampSeconds: Long,
        installBeginTimestampSeconds: Long
    ): InstallAttribution? {
        if (rawReferrer.isNullOrBlank()) return null

        val params = parseQueryParams(rawReferrer)
        if (params.isEmpty()) return null

        val source = params["utm_source"]
            ?.trim()
            ?.lowercase()
            ?.takeIf { SAFE_TOKEN.matches(it) && it in ALLOWED_SOURCES }

        val medium = params["utm_medium"]
            ?.trim()
            ?.lowercase()
            ?.takeIf { SAFE_TOKEN.matches(it) && it in ALLOWED_MEDIUMS }

        val campaign = FinKitCampaign.fromRaw(params["utm_campaign"])

        val content = params["utm_content"]
            ?.trim()
            ?.lowercase()
            ?.takeIf { SAFE_TOKEN.matches(it) }

        val isFromFinKit = source != null
        if (!isFromFinKit && campaign == FinKitCampaign.UNKNOWN) {
            return null
        }

        return InstallAttribution(
            source = source,
            medium = medium,
            campaign = campaign,
            content = content,
            clickTimestampSeconds = clickTimestampSeconds.coerceAtLeast(0L),
            installBeginTimestampSeconds = installBeginTimestampSeconds.coerceAtLeast(0L),
            isFromFinKitEcosystem = isFromFinKit
        )
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val clean = rawQuery.trim().removePrefix("?")
        if (clean.isEmpty()) return result
        val normalized = if (!clean.contains('=') && clean.contains("%3d", ignoreCase = true)) {
            decodeSafe(clean)
        } else {
            clean
        }

        normalized.split("&").forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
            val rawValue = if (idx >= 0) pair.substring(idx + 1) else ""
            val key = decodeSafe(rawKey).trim().lowercase()
            if (key.isNotEmpty()) {
                result[key] = decodeSafe(rawValue)
            }
        }
        return result
    }

    private fun decodeSafe(value: String): String =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }
            .getOrDefault(value)
}

interface InstallReferrerGateway {
    suspend fun fetchOnce(timeoutMs: Long = DEFAULT_TIMEOUT_MS): InstallAttribution?

    companion object {
        const val DEFAULT_TIMEOUT_MS: Long = 1_500L
    }
}

interface InstallAttributionStore {
    val attribution: Flow<InstallAttribution?>

    /**
     * Lee el referrer una única vez en la vida de la instalación.
     * Si ya fue comprobado, devuelve el valor cacheado sin abrir conexión IPC.
     */
    suspend fun captureOnceIfNeeded(gateway: InstallReferrerGateway): InstallAttribution?
}
