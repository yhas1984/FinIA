package com.gastos.feature.ai

/** Bounded process-local health information. No credentials, documents or responses are retained. */
internal class GeminiAvailability {
    private data class Pause(
        val retryAt: Long,
        val preferOthersUntil: Long,
        val status: Int,
        val reason: GeminiFailure
    ) {
        fun error(): GeminiApiException = GeminiApiException(status, "Gemini: ${reason.name} ($status)", reason)
    }

    private val pauses: LinkedHashMap<String, Pause> = linkedMapOf()

    /** After a short outage, keep a recovering model as a last resort for difficult documents. */
    @Synchronized
    fun candidates(key: String, models: List<String>, now: Long): List<String> {
        pauses.entries.removeAll { it.value.preferOthersUntil <= now }
        pauses[key]?.let { throw it.error() }
        val available: MutableList<String> = mutableListOf()
        val recovering: MutableList<String> = mutableListOf()
        var blocked: Pause? = null
        for (model: String in models) {
            val pause: Pause? = pauses["$key:$model"]
            when {
                pause == null -> available.add(model)
                pause.retryAt <= now -> recovering.add(model)
                blocked == null || pause.retryAt < blocked.retryAt -> blocked = pause
            }
        }
        if (available.isEmpty() && recovering.isEmpty()) throw checkNotNull(blocked).error()
        return available + recovering
    }

    @Synchronized
    fun record(key: String, model: String, failure: GeminiApiException, now: Long) {
        val duration: Long = when (failure.category) {
            GeminiFailure.DAILY_QUOTA -> 30 * MINUTE
            GeminiFailure.GLOBAL_QUOTA -> 5 * MINUTE
            GeminiFailure.MODEL_UNAVAILABLE -> 10 * MINUTE
            GeminiFailure.RECOVERABLE -> if (failure.statusCode == 429) MINUTE else 30_000L
            else -> return
        }
        val slot: String = if (failure.category == GeminiFailure.GLOBAL_QUOTA) key else "$key:$model"
        val retryAt: Long = now + maxOf(duration, failure.retryAfterMillis.coerceAtMost(DAY))
        val preferOthersUntil: Long = if (failure.category == GeminiFailure.RECOVERABLE) {
            maxOf(retryAt, now + 5 * MINUTE)
        } else retryAt
        val current: Pause? = pauses[slot]
        if (current != null && current.retryAt > retryAt) return
        pauses[slot] = Pause(retryAt, preferOthersUntil, failure.statusCode, failure.category)
        if (pauses.size > MAX_PAUSES) pauses.remove(pauses.keys.first())
    }

    @Synchronized
    fun recovered(key: String, model: String, started: Long) {
        val slot: String = "$key:$model"
        val pause: Pause = pauses[slot] ?: return
        // A concurrent request may have reported a new outage after this call started.
        if (pause.retryAt <= started) pauses.remove(slot)
    }

    private companion object {
        const val MAX_PAUSES: Int = 32
        const val MINUTE: Long = 60_000L
        const val DAY: Long = 24 * 60 * MINUTE
    }
}
