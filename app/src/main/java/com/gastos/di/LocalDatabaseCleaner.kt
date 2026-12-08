package com.gastos.di

/**
 * Limpia la base principal y la outbox antes de compactar. Un fallo de VACUUM/checkpoint
 * no puede impedir que la otra base (o la outbox) quede vacía.
 */
class LocalDatabaseCleaner(
    private val clearMain: () -> Unit,
    private val clearOutbox: () -> Unit,
    private val compactMain: () -> Unit,
    private val compactOutbox: () -> Unit
) {
    fun clear() {
        var failure: Throwable? = null
        runCatching { clearMain() }.onFailure { failure = failure ?: it }
        runCatching { clearOutbox() }.onFailure { failure = failure ?: it }
        runCatching { compactMain() }.onFailure { failure = failure ?: it }
        runCatching { compactOutbox() }.onFailure { failure = failure ?: it }
        failure?.let { throw it }
    }
}
