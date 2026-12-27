package com.gastos.feature.ai

import com.gastos.domain.model.OcrProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Matches actual input bytes and all options that affect extraction. URIs alone can be reused. */
internal data class ScanInput(
    val key: String,
    val instruction: String,
    val prompt: String,
    val attachment: GeminiInlineDataPart,
    val profile: OcrProfile,
    val currency: String
) {
    override fun toString(): String = "ScanInput($profile)"
}

/** Share only concurrent reads. A later manual reread always starts a new operation. */
internal class InFlightScans {
    private class Pending(val result: Deferred<DocumentReadResult>, var readers: Int = 0)
    private val pending: MutableMap<ScanInput, Pending> = mutableMapOf()

    suspend fun read(input: ScanInput, scan: suspend () -> DocumentReadResult): DocumentReadResult =
        withContext(Dispatchers.IO) {
            ensureActive()
            val active: Pending = synchronized(pending) {
                val current: Pending? = pending[input]
                val entry: Pending = if (current != null && !current.result.isCompleted) current else {
                    // Lifetime belongs to all readers. Cancelling the first must not cancel the others.
                    val work: Deferred<DocumentReadResult> = CoroutineScope(Dispatchers.IO).async(start = CoroutineStart.LAZY) { scan() }
                    Pending(work).also { pending[input] = it }
                }
                entry.readers++
                entry
            }
            try {
                active.result.await()
            } finally {
                synchronized(pending) {
                    if (--active.readers == 0) {
                        pending.remove(input, active)
                        active.result.cancel()
                    }
                }
            }
        }
}
