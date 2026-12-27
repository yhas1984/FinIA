package com.gastos.extension

import kotlin.coroutines.cancellation.CancellationException

/** Optional side effects may fail independently. Never log the payload or consume cancellation. */
inline fun runBestEffort(operation: String, action: () -> Unit) {
    try {
        action()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        SafeLog.w("FinAI", "$operation failed (${failure.javaClass.simpleName})")
    }
}
