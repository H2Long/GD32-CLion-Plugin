package io.github.gd32assistant

import io.github.gd32assistant.serial.LineEnding
import io.github.gd32assistant.serial.SerialMonitor
import io.github.gd32assistant.serial.SerialPortInfo
import io.github.gd32assistant.serial.SerialSession
import io.github.gd32assistant.serial.SerialSettings
import io.github.gd32assistant.serial.SerialState
import io.github.gd32assistant.serial.SerialTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** V2-S01/S02: session loop, line endings and close semantics on a Linux PTY. */
class SerialMonitorTest {

    private val logDir = Files.createTempDirectory("gd32-serial-log-")

    @Test
    fun `opens pty, receives bytes, sends line endings and closes cleanly`() {
        assumeTrue(Files.isExecutable(Path.of("/usr/bin/python3")))
        PtyFixture().use { pty ->
            val monitor = SerialMonitor(PtyTransport(pty.slave), logDir)
            try {
                val error = monitor.open(SerialSettings(port = pty.slave, baud = 115200))
                assertNull(error, error)
                assertEquals(SerialState.OPEN, monitor.snapshot().state)

                pty.writeToMaster("hello\n")
                val chunks = waitForText(monitor, "hello")
                assertTrue(chunks.contains("hello"))
                // Discard the loopback of the first frame before asserting the send direction.
                pty.readFromMaster(1000)

                assertNull(monitor.send("world", LineEnding.CRLF))
                val loopback = pty.readFromMaster(5000).toString(StandardCharsets.UTF_8)
                assertTrue(loopback, loopback.contains("world"))
                assertNull(monitor.send("plain", LineEnding.NONE))
                assertTrue(pty.readFromMaster(5000).toString(StandardCharsets.UTF_8).contains("plain"))

                // Chinese text (multi-byte) arrives through the same decoder.
                pty.writeToMaster("中文\n")
                assertTrue(waitForText(monitor, "中文").contains("中文"))

                assertNotNull(monitor.snapshot().sessionLogPath)
                monitor.close()
                assertEquals(SerialState.CLOSED, monitor.snapshot().state)
                assertTrue(monitor.snapshot().bytesRead > 0)
                assertTrue(monitor.snapshot().bytesWritten > 0)
            } finally {
                monitor.dispose()
            }
        }
    }

    @Test
    fun `device disappearance closes the session`() {
        assumeTrue(Files.isExecutable(Path.of("/usr/bin/python3")))
        PtyFixture().use { pty ->
            val monitor = SerialMonitor(PtyTransport(pty.slave), logDir)
            try {
                assertNull(monitor.open(SerialSettings(port = pty.slave)))
                pty.closeMaster()
                val deadline = System.currentTimeMillis() + 5000
                while (monitor.snapshot().state == SerialState.OPEN && System.currentTimeMillis() < deadline) {
                    Thread.sleep(50)
                }
                assertFalse(monitor.snapshot().open)
            } finally {
                monitor.dispose()
            }
        }
    }

    @Test
    fun `line endings are exact bytes on the transport`() {
        val recorder = RecordingTransport()
        val monitor = SerialMonitor(recorder, logDir)
        try {
            assertNull(monitor.open(SerialSettings(port = "/dev/recorder")))
            assertNull(monitor.send("a", LineEnding.CRLF))
            assertNull(monitor.send("b", LineEnding.LF))
            assertNull(monitor.send("c", LineEnding.NONE))
            assertTrue(recorder.written.toString(StandardCharsets.UTF_8) == "a\r\nb\nc")
        } finally {
            monitor.dispose()
        }
    }

    @Test
    fun `same port cannot be opened twice`() {
        val monitor = SerialMonitor(NoopTransport(), logDir)
        try {
            assertNull(monitor.open(SerialSettings(port = "/dev/fake-gd32")))
            val second = monitor.open(SerialSettings(port = "/dev/fake-gd32"))
            assertNotNull(second)
            assertTrue(second!!.contains("已经"))
        } finally {
            monitor.dispose()
        }
    }

    private fun waitForText(monitor: SerialMonitor, needle: String): String {
        val deadline = System.currentTimeMillis() + 5000
        val builder = StringBuilder()
        while (System.currentTimeMillis() < deadline) {
            monitor.drain().forEach { builder.append(it.text) }
            if (builder.contains(needle)) return builder.toString()
            Thread.sleep(20)
        }
        return builder.toString()
    }

    private class PtyTransport(private val path: String) : SerialTransport {
        override fun enumerate(): List<SerialPortInfo> = listOf(SerialPortInfo(path, "PTY"))
        override fun open(settings: SerialSettings): SerialSession {
            val input = FileInputStream(path)
            val output = FileOutputStream(path)
            return PtySession(path, input, output)
        }
    }

    private class PtySession(
        override val path: String,
        private val input: InputStream,
        private val output: OutputStream,
    ) : SerialSession {
        private val open = AtomicBoolean(true)
        override val isOpen: Boolean get() = open.get()

        override fun read(buffer: ByteArray): Int {
            while (open.get()) {
                val available = input.available()
                if (available <= 0) {
                    Thread.sleep(5)
                    continue
                }
                return input.read(buffer, 0, minOf(available, buffer.size))
            }
            return -1
        }

        override fun write(bytes: ByteArray) {
            output.write(bytes)
            output.flush()
        }

        override fun close() {
            open.set(false)
            runCatching { input.close() }
            runCatching { output.close() }
        }
    }

    private class RecordingTransport : SerialTransport {
        val written = java.io.ByteArrayOutputStream()
        override fun enumerate(): List<SerialPortInfo> = emptyList()
        override fun open(settings: SerialSettings): SerialSession = object : SerialSession {
            override val path = settings.port
            override val isOpen = true
            override fun read(buffer: ByteArray): Int {
                Thread.sleep(20)
                return 0
            }

            override fun write(bytes: ByteArray) {
                written.write(bytes)
            }

            override fun close() = Unit
        }
    }

    private class NoopTransport : SerialTransport {
        override fun enumerate(): List<SerialPortInfo> = emptyList()
        override fun open(settings: SerialSettings): SerialSession = object : SerialSession {
            override val path = settings.port
            override val isOpen = true
            override fun read(buffer: ByteArray): Int {
                Thread.sleep(20)
                return 0
            }

            override fun write(bytes: ByteArray) = Unit
            override fun close() = Unit
        }
    }

    /** A real Linux pseudo-terminal backed by python3, with a slave path we can open. */
    private class PtyFixture : AutoCloseable {
        private val process: Process
        val slave: String
        private val masterWrite: OutputStream
        private val masterRead: InputStream

        init {
            val script = """
                import os, pty, sys, threading
                master, slave = pty.openpty()
                print(os.ttyname(slave), flush=True)
                def forward():
                    while True:
                        data = os.read(0, 1024)
                        if not data:
                            break
                        os.write(master, data)
                threading.Thread(target=forward, daemon=True).start()
                while True:
                    try:
                        data = os.read(master, 1024)
                    except OSError:
                        break
                    if not data:
                        break
                    os.write(1, data)
            """.trimIndent()
            process = ProcessBuilder("/usr/bin/python3", "-c", script)
                .redirectErrorStream(false)
                .start()
            slave = process.inputStream.bufferedReader().readLine()
            masterWrite = process.outputStream
            masterRead = process.inputStream
        }

        fun writeToMaster(text: String) {
            masterWrite.write(text.toByteArray(StandardCharsets.UTF_8))
            masterWrite.flush()
        }

        fun readFromMaster(timeoutMs: Long): ByteArray {
            val deadline = System.currentTimeMillis() + timeoutMs
            val builder = java.io.ByteArrayOutputStream()
            while (System.currentTimeMillis() < deadline) {
                val available = masterRead.available()
                if (available > 0) {
                    builder.write(masterRead.readNBytes(available))
                    break
                }
                Thread.sleep(10)
            }
            return builder.toByteArray()
        }

        fun closeMaster() {
            runCatching { masterWrite.close() }
            runCatching { process.waitFor(2, TimeUnit.SECONDS) }
            runCatching { process.destroyForcibly() }
        }

        override fun close() {
            runCatching { process.destroyForcibly() }
        }
    }
}
