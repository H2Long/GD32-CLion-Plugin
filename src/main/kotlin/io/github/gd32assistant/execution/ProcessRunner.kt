package io.github.gd32assistant.execution

import com.intellij.execution.configurations.GeneralCommandLine
import io.github.gd32assistant.domain.CommandResult
import io.github.gd32assistant.domain.CommandSpec
import io.github.gd32assistant.domain.Outcome
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Runs external tools with an argv list (never a shell string), streams stdout and stderr
 * concurrently to avoid pipe deadlocks, keeps an in-memory bounded tail, writes the complete
 * output to a log file, and only terminates processes it started itself.
 */
interface ProcessRunner {
    fun run(
        spec: CommandSpec,
        logFile: Path? = null,
        onOutput: ((String) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): CommandResult
}

class DefaultProcessRunner : ProcessRunner {

    override fun run(
        spec: CommandSpec,
        logFile: Path?,
        onOutput: ((String) -> Unit)?,
        isCancelled: () -> Boolean,
    ): CommandResult {
        val startedAt = System.currentTimeMillis()
        val buffer = BoundedTextBuffer(MAX_BUFFERED_CHARS)
        val cancelled = AtomicBoolean(false)
        val timedOut = AtomicBoolean(false)

        val writer: BufferedWriter? = logFile?.let { path ->
            Files.createDirectories(path.parent)
            Files.newBufferedWriter(path, StandardCharsets.UTF_8).also { out ->
                out.write("# task: ${spec.name}\n")
                out.write("# started: ${java.time.Instant.now()}\n")
                out.write("# cwd: ${spec.workingDirectory}\n")
                out.write("# command: ${spec.executable}\n")
                spec.args.forEach { out.write("#   arg: $it\n") }
                out.flush()
            }
        }

        fun emit(text: String) {
            buffer.append(text)
            synchronized(this) {
                runCatching {
                    writer?.write(text)
                    writer?.flush()
                }
            }
            onOutput?.invoke(text)
        }

        val process: Process
        try {
            val commandLine = GeneralCommandLine(spec.executable)
                .withParameters(spec.args)
                .withWorkDirectory(spec.workingDirectory)
                .withCharset(StandardCharsets.UTF_8)
            if (spec.environment.isNotEmpty()) {
                commandLine.withEnvironment(spec.environment)
            }
            process = commandLine.createProcess()
        } catch (e: Exception) {
            runCatching { writer?.close() }
            val message = "无法启动 ${spec.executable}：${e.message}\n"
            buffer.append(message)
            return CommandResult(
                spec = spec,
                exitCode = null,
                outcome = Outcome.FAILED,
                startedAtMillis = startedAt,
                durationMillis = System.currentTimeMillis() - startedAt,
                logPath = logFile?.toString() ?: "",
                boundedTail = buffer.text(),
            )
        }

        emit("[${spec.name}] ${spec.workingDirectory}\n")
        emit("> ${spec.executable} ${spec.args.joinToString(" ")}\n")

        val readers = listOf(
            streamReader(process.inputStream, "stdout", ::emit),
            streamReader(process.errorStream, "stderr", ::emit),
        )

        val watchdog = thread(name = "gd32-process-watchdog", isDaemon = true) {
            while (process.isAlive) {
                if (isCancelled()) {
                    cancelled.set(true)
                    terminate(process)
                    break
                }
                if (System.currentTimeMillis() - startedAt > spec.timeoutMillis) {
                    timedOut.set(true)
                    emit("\n[超时] 超过 ${spec.timeoutMillis} ms，正在终止进程\n")
                    terminate(process)
                    break
                }
                Thread.sleep(POLL_MILLIS)
            }
        }

        val exitCode = try {
            process.waitFor()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            terminate(process)
            null
        }
        readers.forEach { runCatching { it.join(READER_JOIN_TIMEOUT_MILLIS) } }
        watchdog.interrupt()
        runCatching { watchdog.join(1000) }
        runCatching { writer?.close() }

        val outcome = when {
            cancelled.get() -> Outcome.CANCELLED
            timedOut.get() -> Outcome.TIMED_OUT
            exitCode == 0 -> Outcome.SUCCESS
            else -> Outcome.FAILED
        }
        return CommandResult(
            spec = spec,
            exitCode = exitCode,
            outcome = outcome,
            startedAtMillis = startedAt,
            durationMillis = System.currentTimeMillis() - startedAt,
            logPath = logFile?.toString() ?: "",
            boundedTail = buffer.text(),
        )
    }

    private fun streamReader(stream: java.io.InputStream, name: String, emit: (String) -> Unit): Thread {
        return thread(name = "gd32-$name-reader", isDaemon = true) {
            try {
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
                    val chunk = CharArray(4096)
                    while (true) {
                        val read = reader.read(chunk)
                        if (read < 0) break
                        if (read > 0) emit(String(chunk, 0, read))
                    }
                }
            } catch (e: Exception) {
                runCatching { emit("\n[$name] 读取失败：${e.message}\n") }
            }
        }
    }

    private fun terminate(process: Process) {
        // Kill the owned process tree first: a shell wrapper would otherwise leave `sleep` holding
        // the stdout/stderr pipes open and block the reader threads.
        runCatching { process.descendants().forEach { it.destroy() } }
        runCatching { process.destroy() }
        val deadline = System.currentTimeMillis() + GRACEFUL_KILL_MILLIS
        while (process.isAlive && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        runCatching { process.descendants().forEach { it.destroyForcibly() } }
        if (process.isAlive) {
            runCatching { process.destroyForcibly() }
        }
        // Unblock any reader still waiting on a pipe held by a killed descendant.
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
    }

    /** Keeps the last [limit] characters for UI/log tails without unbounded memory growth. */
    class BoundedTextBuffer(private val limit: Int) {
        private val builder = StringBuilder()

        @Synchronized
        fun append(text: String) {
            builder.append(text)
            if (builder.length > limit) {
                builder.delete(0, builder.length - limit)
            }
        }

        @Synchronized
        fun text(): String = builder.toString()
    }

    companion object {
        const val MAX_BUFFERED_CHARS = 2 * 1024 * 1024
        private const val POLL_MILLIS = 100L
        private const val GRACEFUL_KILL_MILLIS = 1000L
        private const val READER_JOIN_TIMEOUT_MILLIS = 5000L
    }
}
