package io.github.gd32assistant

import io.github.gd32assistant.state.OutputKind
import io.github.gd32assistant.state.OutputStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** V2-U15: output is bounded and drain-based; no unbounded EDT queue. */
class OutputStoreTest {

    @Test
    fun `drain returns chunks once and keeps full text bounded`() {
        val store = OutputStore()
        store.append(OutputKind.COMMAND, "hello ")
        store.append(OutputKind.SYSTEM, "world")
        val first = store.drain()
        assertEquals(2, first.size)
        assertTrue(store.drain().isEmpty())
        assertEquals("hello world", store.fullText())
        store.clear()
        assertEquals("", store.fullText())
        store.dispose()
    }

    @Test
    fun `ring buffer keeps the tail`() {
        val store = OutputStore()
        val chunk = "x".repeat(1024)
        repeat(OutputStore.MAX_CHARS / 1024 + 100) { store.append(OutputKind.COMMAND, chunk) }
        assertTrue(store.fullText().length <= OutputStore.MAX_CHARS)
        assertTrue(store.fullText().all { it == 'x' })
        store.dispose()
    }

    @Test
    fun `scheduling flag coalesces UI flushes`() {
        val store = OutputStore()
        assertTrue(store.markScheduled())
        assertTrue(!store.markScheduled())
        store.resetScheduled()
        assertTrue(store.markScheduled())
        store.dispose()
    }
}
