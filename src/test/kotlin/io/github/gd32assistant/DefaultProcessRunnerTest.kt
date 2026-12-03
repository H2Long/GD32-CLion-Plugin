package io.github.gd32assistant

import io.github.gd32assistant.domain.CommandSpec
import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.execution.DefaultProcessRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class DefaultProcessRunnerTest {

    private val runner = DefaultProcessRunner()

    private fun spec(
        executable: String,
        args: List<String>,
        timeoutMillis: Long = 10_000,
        cwd: String = System.getProperty("java.io.tmpdir"),
    ) = CommandSpec("test", executable, args, cwd, timeoutMillis = timeoutMillis)

    @Test
    fun `captures stdout stderr and exit code`() {
        val log = Files.createTempFile("gd32-runner", ".log")
        val result = runner.run(
            spec("/bin/sh", listOf("-c", "echo hello; echo oops >&2; exit 3")),
            logFile = log,
        )
        assertEquals(Outcome.FAILED, result.outcome)
        assertEquals(3, result.exitCode)
        assertTrue(result.boundedTail.contains("hello"))
        assertTrue(result.boundedTail.contains("oops"))
        val logText = Files.readString(log)
        assertTrue(logText.contains("hello"))
        assertTrue(logText.contains("arg: -c"))
    }

    @Test
    fun `success returns success outcome`() {
        val result = runner.run(spec("/bin/sh", listOf("-c", "exit 0")))
        assertEquals(Outcome.SUCCESS, result.outcome)
        assertTrue(result.succeeded)
    }

    @Test
    fun `missing executable is reported without throwing`() {
        val result = runner.run(spec("/definitely/not/a/binary", emptyList()))
        assertEquals(Outcome.FAILED, result.outcome)
        assertTrue(result.boundedTail.contains("无法启动"))
    }

    @Test
    fun `large output is drained without deadlock and the tail is bounded`() {
        val result = runner.run(spec("/bin/sh", listOf("-c", "seq 1 200000 1>&2; seq 1 200000")))
        assertEquals(Outcome.SUCCESS, result.outcome)
        assertTrue(result.boundedTail.length <= DefaultProcessRunner.MAX_BUFFERED_CHARS)
        assertTrue(result.boundedTail.contains("200000"))
    }

    @Test
    fun `cancellation terminates only the owned process`() {
        val cancelled = AtomicBoolean(false)
        val result = AtomicReference<io.github.gd32assistant.domain.CommandResult>()
        val thread = Thread {
            result.set(runner.run(spec("/bin/sh", listOf("-c", "sleep 30"), timeoutMillis = 60_000), isCancelled = { cancelled.get() }))
        }
        thread.start()
        Thread.sleep(400)
        cancelled.set(true)
        thread.join(10_000)
        assertEquals(Outcome.CANCELLED, result.get().outcome)
    }

    @Test
    fun `timeout is reported as timed out`() {
        val started = System.currentTimeMillis()
        val result = runner.run(spec("/bin/sh", listOf("-c", "sleep 30"), timeoutMillis = 500))
        val elapsed = System.currentTimeMillis() - started
        assertEquals(Outcome.TIMED_OUT, result.outcome)
        assertTrue("elapsed=$elapsed", elapsed < 10_000)
    }

    @Test
    fun `working directory and environment are honoured`() {
        val dir = Fixtures.tempDir()
        val result = runner.run(
            spec("/bin/sh", listOf("-c", "pwd; echo \"\$GD32_TEST_VALUE\""), cwd = dir.toString()).copy(
                environment = mapOf("GD32_TEST_VALUE" to "属于测试 值"),
            ),
        )
        assertEquals(Outcome.SUCCESS, result.outcome)
        assertTrue(result.boundedTail.contains(dir.fileName.toString()))
        assertTrue(result.boundedTail.contains("属于测试 值"))
    }

    @Test
    fun `argv is passed verbatim without shell interpretation`() {
        val dir = Fixtures.tempDir()
        val tricky = "a b; echo injected"
        val result = runner.run(spec("/bin/sh", listOf("-c", "printf '%s' \"$1\"", "sh", tricky), cwd = dir.toString()))
        assertEquals(Outcome.SUCCESS, result.outcome)
        assertTrue(result.boundedTail.contains(tricky))
    }
}
