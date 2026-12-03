package io.github.gd32assistant.state

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/** Where an output chunk came from. Serial data is never mixed into build stdout. */
enum class OutputKind { COMMAND, SYSTEM, SERIAL }

data class OutputChunk(val kind: OutputKind, val text: String)

/**
 * Bounded output store shared by task execution and UI. Appending never performs one EDT
 * `invokeLater` per byte: the output page drains chunks on a short timer and the log text is capped.
 */
class OutputStore : Disposable {

    private val chunks = ArrayDeque<OutputChunk>()
    private val listeners = CopyOnWriteArrayList<(OutputChunk) -> Unit>()
    private val text = StringBuilder()
    private val scheduled = AtomicBoolean(false)

    @Volatile
    private var disposed = false

    fun addListener(parent: Disposable, listener: (OutputChunk) -> Unit) {
        listeners += listener
        Disposer.register(parent) { listeners -= listener }
    }

    @Synchronized
    fun append(chunk: OutputChunk) {
        if (disposed) return
        chunks.addLast(chunk)
        if (chunks.size > MAX_CHUNKS) chunks.removeFirst()
        text.append(chunk.text)
        if (text.length > MAX_CHARS) text.delete(0, text.length - MAX_CHARS)
    }

    fun append(kind: OutputKind, text: String) = append(OutputChunk(kind, text))

    @Synchronized
    fun drain(): List<OutputChunk> {
        if (chunks.isEmpty()) return emptyList()
        val copy = chunks.toList()
        chunks.clear()
        return copy
    }

    @Synchronized
    fun fullText(): String = text.toString()

    @Synchronized
    fun clear() {
        chunks.clear()
        text.setLength(0)
    }

    /** Returns true once per caller until [resetScheduled]. Used to coalesce UI flushes. */
    fun markScheduled(): Boolean = scheduled.compareAndSet(false, true)

    fun resetScheduled() {
        scheduled.set(false)
    }

    override fun dispose() {
        disposed = true
        listeners.clear()
        clear()
    }

    companion object {
        const val MAX_CHARS = 2 * 1024 * 1024
        private const val MAX_CHUNKS = 4096
    }
}
