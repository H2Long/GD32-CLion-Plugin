package io.github.gd32assistant

import io.github.gd32assistant.serial.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Deterministic regression tests for binary reception and delayed native-reader shutdown. */
class SerialMonitorLifecycleTest {
    @Test
    fun `hex data retains every byte when utf8 characters span reads`() {
        val session = ControlledSession("/dev/gd32-binary-regression")
        val monitor = monitor(session)
        try {
            assertNull(monitor.open(SerialSettings(port = session.path)))
            val bytes = "中".toByteArray(Charsets.UTF_8)
            session.incoming.put(byteArrayOf(bytes[0]))
            await { monitor.snapshot().bytesRead == 1L }
            session.incoming.put(bytes.copyOfRange(1, bytes.size))
            await { monitor.snapshot().bytesRead == 3L }
            val received = monitor.drain()
            assertArrayEquals(bytes, received.flatMap { it.raw?.toList().orEmpty() }.toByteArray())
            assertEquals("中", received.joinToString("") { it.text })
        } finally {
            monitor.dispose()
        }
    }

    @Test
    fun `old reader cannot close a newly opened session`() {
        val first = ControlledSession("/dev/gd32-reopen-regression", blockUntilReleased = true)
        val second = ControlledSession(first.path)
        val monitor = monitor(first, second)
        try {
            assertNull(monitor.open(SerialSettings(port = first.path)))
            assertTrue(first.readStarted.await(2, TimeUnit.SECONDS))
            monitor.close()
            assertNull(monitor.open(SerialSettings(port = second.path)))
            first.releaseRead.countDown()
            first.reader!!.join(3000)
            assertFalse("old reader should exit", first.reader!!.isAlive)
            assertTrue("old reader must not close the new port", second.isOpen)
            assertEquals(SerialState.OPEN, monitor.snapshot().state)
            second.incoming.put("new session".toByteArray())
            await { monitor.fullText().contains("new session") }
        } finally {
            first.releaseRead.countDown()
            monitor.dispose()
        }
    }

    @Test
    fun `disposed monitor cannot acquire another port`() {
        val session = ControlledSession("/dev/gd32-disposed-regression")
        val monitor = monitor(session)
        monitor.dispose()
        try {
            assertNotNull(monitor.open(SerialSettings(port = session.path)))
            assertFalse(monitor.snapshot().open)
        } finally {
            monitor.dispose()
        }
    }

    @Test
    fun `drain bounds each display batch and retains the rest in order`() {
        val session = ControlledSession("/dev/gd32-drain-regression")
        val monitor = monitor(session)
        try {
            assertNull(monitor.open(SerialSettings(port = session.path)))
            repeat(150) { session.incoming.put(byteArrayOf(('A'.code + it % 26).toByte())) }
            await { monitor.snapshot().bytesRead == 150L }
            val first = monitor.drain()
            assertEquals(64, first.size)
            val all = first + monitor.drain() + monitor.drain()
            assertEquals(150, all.size)
            assertEquals((0 until 150).map { ('A'.code + it % 26).toChar() }.joinToString(""),
                all.joinToString("") { it.text })
        } finally {
            monitor.dispose()
        }
    }

    @Test
    fun `rapid reopen preserves distinct logs and earlier contents`() {
        val path = "/dev/gd32-logs-regression"
        val sessions = Array(4) { ControlledSession(path) }
        val monitor = monitor(*sessions)
        val paths = mutableListOf<java.nio.file.Path>()
        try {
            for ((index, session) in sessions.withIndex()) {
                assertNull(monitor.open(SerialSettings(port = path)))
                session.incoming.put("session $index".toByteArray())
                await { monitor.snapshot().bytesRead > 0 }
                paths.add(java.nio.file.Path.of(monitor.snapshot().sessionLogPath!!))
                monitor.close()
            }
            assertEquals(4, paths.distinct().size)
            paths.forEachIndexed { index, log -> assertEquals("session $index", Files.readString(log)) }
        } finally {
            monitor.dispose()
        }
    }

    private fun monitor(vararg sessions: ControlledSession): SerialMonitor {
        val pending = java.util.ArrayDeque(sessions.toList())
        return SerialMonitor(object : SerialTransport {
            override fun enumerate() = emptyList<SerialPortInfo>()
            override fun open(settings: SerialSettings): SerialSession = pending.removeFirst()
        }, Files.createTempDirectory("gd32-serial-lifecycle-"))
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(5)
        assertTrue("serial operation did not finish", condition())
    }

    private class ControlledSession(
        override val path: String,
        private val blockUntilReleased: Boolean = false,
    ) : SerialSession {
        private val opened = AtomicBoolean(true)
        val incoming = LinkedBlockingQueue<ByteArray>()
        val readStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        @Volatile var reader: Thread? = null
        override val isOpen get() = opened.get()
        override fun read(buffer: ByteArray): Int {
            reader = Thread.currentThread()
            readStarted.countDown()
            if (blockUntilReleased) {
                check(releaseRead.await(10, TimeUnit.SECONDS))
                return -1
            }
            val bytes = incoming.poll(20, TimeUnit.MILLISECONDS) ?: return if (isOpen) 0 else -1
            bytes.copyInto(buffer)
            return bytes.size
        }
        override fun write(bytes: ByteArray) = Unit
        override fun close() { opened.set(false) }
    }
}
