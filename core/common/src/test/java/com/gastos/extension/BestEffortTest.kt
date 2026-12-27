package com.gastos.extension

import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class BestEffortTest {
    @Test
    fun `optional work tolerates an unavailable service`() {
        runBestEffort("service") { throw IllegalStateException("offline") }
    }

    @Test
    fun `cancellation propagates without replacing its cause`() {
        val cancelled = CancellationException("screen closed")
        val thrown = assertThrows(CancellationException::class.java) {
            runBestEffort("service") { throw cancelled }
        }
        assertSame(cancelled, thrown)
    }

    @Test
    fun `errors are never treated as optional failures`() {
        assertThrows(AssertionError::class.java) {
            runBestEffort("service") { throw AssertionError("bug") }
        }
    }
}
