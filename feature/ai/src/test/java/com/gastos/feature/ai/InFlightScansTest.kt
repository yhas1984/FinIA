package com.gastos.feature.ai

import com.gastos.domain.model.OcrProfile
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class InFlightScansTest {
    private val scans: InFlightScans = InFlightScans()
    private val input: ScanInput = ScanInput("test", "scan", "ES",
        GeminiInlineDataPart("image/jpeg", "sample"), OcrProfile.FAST, "EUR")
    private val result: DocumentReadResult = DocumentReader.parse("""{"tipo_documento":"ticket","total":45.7}""")

    @Test fun identicalRequestsShareOneReadAndLaterRereadsAreFresh(): Unit = runBlocking(Dispatchers.IO) {
        withTimeout(5_000) {
            val calls = AtomicInteger()
            val release = CompletableDeferred<Unit>()
            val readers = List(8) {
                async(start = CoroutineStart.UNDISPATCHED) {
                    scans.read(input.copy()) {
                        calls.incrementAndGet()
                        release.await()
                        result
                    }
                }
            }
            release.complete(Unit)
            readers.awaitAll().forEach { assertSame(result, it) }
            assertEquals(1, calls.get())
            scans.read(input) { calls.incrementAndGet(); result }
            assertEquals(2, calls.get())
        }
    }

    @Test fun profilesKeysPromptsCurrenciesAndContentNeverShareResults(): Unit = runBlocking(Dispatchers.IO) {
        withTimeout(5_000) {
            val release = CompletableDeferred<Unit>()
            val first = async(start = CoroutineStart.UNDISPATCHED) { scans.read(input) { release.await(); result } }
            try {
                for (other in listOf(input.copy(profile = OcrProfile.THOROUGH), input.copy(key = "other"),
                    input.copy(prompt = "CA"), input.copy(instruction = "other"), input.copy(currency = "USD"),
                    input.copy(attachment = input.attachment.copy(data = "different")),
                    input.copy(attachment = input.attachment.copy(mimeType = "application/pdf")))) {
                    val separate = DocumentReadResult.Failure("independent")
                    assertSame(separate, scans.read(other) { separate })
                }
            } finally { release.complete(Unit) }
            assertSame(result, first.await())
        }
    }

    @Test fun cancellingOneReaderPreservesTheOtherAndCancellingAllStopsWork(): Unit = runBlocking(Dispatchers.IO) {
        withTimeout(5_000) {
            val started = CompletableDeferred<Unit>()
            val ended = CompletableDeferred<Unit>()
            val first = async(start = CoroutineStart.UNDISPATCHED) {
                scans.read(input) {
                    try {
                        started.complete(Unit)
                        awaitCancellation()
                    } finally { ended.complete(Unit) }
                }
            }
            started.await()
            val second = async(start = CoroutineStart.UNDISPATCHED) { scans.read(input) { error("Repeated request") } }
            first.cancelAndJoin()
            assertFalse(ended.isCompleted)
            second.cancelAndJoin()
            ended.await()
            assertSame(result, scans.read(input) { result })
        }
    }

    @Test fun aFailureIsNeverCached(): Unit = runBlocking {
        try {
            scans.read(input) { throw GeminiApiException(503, "temporary") }
            fail()
        } catch (error: GeminiApiException) { assertEquals(503, error.statusCode) }
        assertSame(result, scans.read(input) { result })
    }
}
