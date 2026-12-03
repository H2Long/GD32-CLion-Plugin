package io.github.gd32assistant.serial

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import java.io.BufferedWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Host-side serial monitor. Reads continuously on a daemon thread, keeps a bounded display ring,
 * writes a session log outside the build directory, and never touches the MCU. Pausing display
 * does not stop reading; overflow is counted and reported.
 */
class SerialMonitor(
    private val transport: SerialTransport,
    private val logDirectory: Path,
) : Disposable {

    private val stateLock = Any()
    private val listeners = CopyOnWriteArrayList<(SerialChunk) -> Unit>()
    private val snapshotListeners = CopyOnWriteArrayList<(SerialSnapshot) -> Unit>()
    private val chunks = LinkedBlockingQueue<SerialChunk>(MAX_CHUNKS)
    private val text = StringBuilder()
    private val decoder = IncrementalTextDecoder()

    @Volatile
    private var snapshot = SerialSnapshot()

    @Volatile
    private var session: SerialSession? = null

    @Volatile
    private var reader: Thread? = null

    @Volatile
    private var log: BufferedWriter? = null

    private val stopRequested = AtomicBoolean(false)
    private val readBytes = AtomicLong(0)
    private val writtenBytes = AtomicLong(0)
    private val dropped = AtomicLong(0)

    fun snapshot(): SerialSnapshot = snapshot

    fun addListener(parent: Disposable, listener: (SerialChunk) -> Unit) {
        listeners += listener
        Disposer.register(parent) { listeners -= listener }
    }

    fun addSnapshotListener(parent: Disposable, listener: (SerialSnapshot) -> Unit) {
        snapshotListeners += listener
        Disposer.register(parent) { snapshotListeners -= listener }
    }

    /** Opens the port. Returns null on success, or a user-facing error message. */
    fun open(settings: SerialSettings): String? {
        synchronized(stateLock) {
            if (session != null) return "串口监视已经在运行"
            if (!settings.valid) return "串口参数无效：请选择设备并填写正整数波特率"
            if (!SerialPortRegistry.claim(settings.port)) {
                return "串口 ${settings.port} 已被本插件的另一个窗口占用"
            }
            update(snapshot.copy(state = SerialState.OPENING, settings = settings, error = null))
            val opened = try {
                transport.open(settings)
            } catch (e: Throwable) {
                SerialPortRegistry.release(settings.port)
                update(
                    snapshot.copy(
                        state = SerialState.ERROR,
                        settings = settings,
                        error = e.message ?: "无法打开串口",
                    ),
                )
                return e.message ?: "无法打开串口"
            }
            session = opened
            stopRequested.set(false)
            decoder.reset()
            readBytes.set(0)
            writtenBytes.set(0)
            dropped.set(0)
            val logPath = createLogFile(settings)
            log = runCatching {
                Files.createDirectories(logPath.parent)
                Files.newBufferedWriter(logPath, StandardCharsets.UTF_8)
            }.getOrNull()
            update(
                snapshot.copy(
                    state = SerialState.OPEN,
                    settings = settings,
                    error = null,
                    bytesRead = 0,
                    bytesWritten = 0,
                    droppedChunks = 0,
                    sessionLogPath = logPath.toString(),
                ),
            )
            reader = Thread({ readLoop(opened) }, "gd32-serial-reader").apply {
                isDaemon = true
                start()
            }
            return null
        }
    }

    fun close() {
        synchronized(stateLock) {
            stopRequested.set(true)
            val current = session
            session = null
            runCatching { current?.close() }
            val thread = reader
            reader = null
            if (thread != null && thread !== Thread.currentThread()) {
                runCatching { thread.join(1500) }
            }
            runCatching { log?.flush() }
            runCatching { log?.close() }
            log = null
            current?.path?.let { SerialPortRegistry.release(it) }
            decoder.reset()
            update(
                snapshot.copy(
                    state = SerialState.CLOSED,
                    error = null,
                    bytesRead = readBytes.get(),
                    bytesWritten = writtenBytes.get(),
                    droppedChunks = dropped.get(),
                ),
            )
        }
    }

    fun send(text: String, lineEnding: LineEnding): String? {
        val current = session ?: return "串口没有打开"
        return try {
            val bytes = text.toByteArray(StandardCharsets.UTF_8) + lineEnding.bytes
            current.write(bytes)
            writtenBytes.addAndGet(bytes.size.toLong())
            update(snapshot.copy(bytesWritten = writtenBytes.get()))
            null
        } catch (e: Throwable) {
            val message = "发送失败：${e.message}"
            update(snapshot.copy(state = SerialState.ERROR, error = message))
            closeQuietly()
            message
        }
    }

    fun drain(): List<SerialChunk> {
        val result = mutableListOf<SerialChunk>()
        chunks.drainTo(result)
        return result
    }

    fun fullText(): String = synchronized(text) { text.toString() }

    fun clearDisplay() {
        chunks.clear()
        synchronized(text) { text.setLength(0) }
    }

    fun appendLocalNotice(message: String) {
        val chunk = SerialChunk("\n[监视] $message\n", System.currentTimeMillis(), false)
        chunks.offer(chunk)
        synchronized(text) {
            text.append(chunk.text)
            if (text.length > MAX_TEXT_CHARS) text.delete(0, text.length - MAX_TEXT_CHARS)
        }
        listeners.forEach { runCatching { it(chunk) } }
    }

    private fun readLoop(active: SerialSession) {
        val buffer = ByteArray(4096)
        try {
            while (!stopRequested.get() && active.isOpen) {
                val count = active.read(buffer)
                if (count < 0) break
                if (count == 0) {
                    Thread.sleep(10)
                    continue
                }
                readBytes.addAndGet(count.toLong())
                val decoded = decoder.decode(buffer, count)
                val chunk = SerialChunk(decoded, System.currentTimeMillis(), false, buffer.copyOf(count))
                if (decoded.isNotEmpty()) emit(chunk)
                runCatching { log?.write(decoded); log?.flush() }
                update(snapshot.copy(bytesRead = readBytes.get(), droppedChunks = dropped.get()))
            }
        } catch (e: Throwable) {
            if (!stopRequested.get()) {
                update(snapshot.copy(state = SerialState.ERROR, error = "串口读取失败：${e.message}"))
            }
        } finally {
            if (!stopRequested.get()) {
                // Device disappeared or peer closed the PTY.
                closeQuietly()
            }
        }
    }

    private fun emit(chunk: SerialChunk) {
        if (chunks.size >= MAX_CHUNKS) {
            chunks.poll()
            dropped.incrementAndGet()
        }
        chunks.offer(chunk)
        synchronized(text) {
            text.append(chunk.text)
            if (text.length > MAX_TEXT_CHARS) text.delete(0, text.length - MAX_TEXT_CHARS)
        }
        listeners.forEach { runCatching { it(chunk) } }
    }

    private fun closeQuietly() {
        synchronized(stateLock) {
            val current = session ?: return
            session = null
            runCatching { current.close() }
            runCatching { log?.close() }
            log = null
            SerialPortRegistry.release(current.path)
            update(snapshot.copy(state = SerialState.CLOSED))
        }
    }

    private fun createLogFile(settings: SerialSettings): Path {
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val port = settings.port.replace(Regex("[^A-Za-z0-9_.-]+"), "_")
        return logDirectory.resolve("serial-$stamp-$port.log")
    }

    private fun update(next: SerialSnapshot) {
        snapshot = next
        snapshotListeners.forEach { runCatching { it(next) } }
    }

    fun activePath(): String? = snapshot.settings.port.takeIf { snapshot.open }

    override fun dispose() {
        close()
        listeners.clear()
        snapshotListeners.clear()
        chunks.clear()
    }

    companion object {
        private const val MAX_CHUNKS = 4096
        private const val MAX_TEXT_CHARS = 1024 * 1024
    }
}

/** Process-wide port ownership, so two project windows cannot silently fight over one device. */
object SerialPortRegistry {
    private val claimed = ConcurrentHashMap.newKeySet<String>()

    fun claim(path: String): Boolean = claimed.add(path)
    fun release(path: String) {
        claimed.remove(path)
    }
}
