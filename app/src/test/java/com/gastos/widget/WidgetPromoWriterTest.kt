package com.gastos.widget

import com.gastos.domain.widget.WidgetPromoState
import com.gastos.domain.widget.WidgetPromoStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetPromoWriterTest {

    private class FakeStore(private val fail: Boolean = false) : WidgetPromoStore {
        var captures = 0
        var shown = 0

        override val state: Flow<WidgetPromoState> = flowOf(WidgetPromoState())

        override suspend fun recordCaptureSaved() {
            if (fail) error("boom")
            captures++
        }

        override suspend fun markShown() {
            if (fail) error("boom")
            shown++
        }
    }

    @Test
    fun `writer persists capture and shown through its own scope`() {
        val store = FakeStore()
        val writer = WidgetPromoWriter(store, CoroutineScope(Dispatchers.Unconfined))

        writer.recordCaptureSaved()
        writer.markShown()
        writer.markShown()

        assertEquals(1, store.captures)
        assertEquals(2, store.shown)
    }

    @Test
    fun `writer swallows storage failures without crashing the caller`() {
        val writer = WidgetPromoWriter(FakeStore(fail = true), CoroutineScope(Dispatchers.Unconfined))

        writer.recordCaptureSaved()
        writer.markShown()
    }
}
