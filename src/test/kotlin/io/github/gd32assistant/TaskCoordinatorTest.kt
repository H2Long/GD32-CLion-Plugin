package io.github.gd32assistant

import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.TaskReport
import io.github.gd32assistant.execution.FlashSummary
import io.github.gd32assistant.execution.TaskBusyException
import io.github.gd32assistant.execution.TaskCoordinator
import io.github.gd32assistant.execution.TaskListener
import io.github.gd32assistant.execution.TaskOperation
import io.github.gd32assistant.execution.TaskState
import io.github.gd32assistant.tasks.TaskRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * V2-U03/U04/U07: one terminal event, flash confirmation inside the gate, CANCELLED is not success,
 * configure/clean may succeed without an ELF.
 */
class TaskCoordinatorTest {

    private val runner = FakeProcessRunner()
    private val project = Fixtures.tempDir()
    private val coordinator = TaskCoordinator(runner = runner, logDirectory = project.resolve(".gd32/logs"))

    private fun operation(taskId: String, tools: io.github.gd32assistant.tools.ToolchainSnapshot = Fixtures.tools()) =
        TaskOperation(
            definition = TaskRegistry.require(taskId),
            projectRoot = project,
            config = Fixtures.config(),
            device = Fixtures.device(),
            profile = Profile.DEBUG,
            tools = tools,
        )

    private fun run(
        taskId: String,
        listener: TaskListener = TaskListener.NOOP,
        tools: io.github.gd32assistant.tools.ToolchainSnapshot = Fixtures.tools(),
        confirmFlash: (FlashSummary) -> Boolean = { true },
    ): TaskReport = coordinator.run(operation(taskId, tools), listener, confirmFlash)

    @Test
    fun `build succeeds and reports the freshly built elf`() {
        Fixtures.fakeElf(project)
        val report = run("build")
        assertEquals(Outcome.SUCCESS, report.finalOutcome)
        assertEquals(2, report.steps.size)
        assertEquals(2, runner.calls.size)
        assertEquals("--preset", runner.calls[0].args[0])
        assertEquals("--build", runner.calls[1].args[0])
        assertTrue(report.artifacts!!.elf.endsWith("gd32f303cc.elf"))
    }

    @Test
    fun `configure failure stops the build step`() {
        runner.handler = { spec -> if (spec.name.startsWith("Configure")) runner.failure(spec, 2) else runner.success(spec) }
        val report = run("build")
        assertEquals(Outcome.FAILED, report.finalOutcome)
        assertEquals(1, runner.calls.size)
        assertEquals(1, report.steps.size)
    }

    @Test
    fun `success without an elf is a failure for firmware tasks`() {
        val report = run("build")
        assertEquals(Outcome.FAILED, report.finalOutcome)
        assertTrue(report.message.contains("缺少产物"))
    }

    @Test
    fun `stale elf is not presented as a new build result`() {
        Fixtures.fakeElf(project, content = "old")
        runner.handler = { spec -> if (spec.name.startsWith("Build")) runner.failure(spec) else runner.success(spec) }
        val report = run("build")
        assertEquals(Outcome.FAILED, report.finalOutcome)
        assertEquals(null, report.artifacts)
    }

    @Test
    fun `configure succeeds without requiring an elf`() {
        Files.createDirectories(project.resolve("build/gd32-assistant/debug"))
        val report = run("configure")
        assertEquals(Outcome.SUCCESS, report.finalOutcome)
        assertEquals(1, report.steps.size)
        assertEquals(null, report.artifacts)
        assertTrue(
            Files.isRegularFile(
                project.resolve("build/gd32-assistant/debug/${io.github.gd32assistant.execution.DeleteManagedBuildOperation.MARKER_NAME}"),
            ),
        )
    }

    @Test
    fun `clean without a managed cache is skipped not failed`() {
        val report = run("clean")
        assertEquals(Outcome.SKIPPED, report.finalOutcome)
        assertTrue(report.message.contains("无需清理"))
        assertEquals(0, runner.calls.size)
    }

    @Test
    fun `clean with a cache runs cmake clean and does not build`() {
        Fixtures.createFile(project.resolve("build/gd32-assistant/debug/CMakeCache.txt"), "")
        val report = run("clean")
        assertEquals(Outcome.SUCCESS, report.finalOutcome)
        assertEquals(1, runner.calls.size)
        assertTrue(runner.calls[0].args.contains("clean"))
        assertFalse(runner.calls.any { it.args.size >= 3 && it.args[0] == "--build" && it.args[1] == "--preset" })
    }

    @Test
    fun `check without openocd skips only the openocd step`() {
        Fixtures.fakeElf(project)
        val tools = Fixtures.tools().copy(openocdExecutable = "", openocdScripts = "")
        val report = run("check", tools = tools)
        assertEquals(Outcome.SUCCESS, report.finalOutcome)
        assertEquals(3, runner.calls.size)
        assertEquals(1, report.skippedChecks.size)
        assertTrue(report.message.contains("OpenOCD"))
        assertTrue(report.steps.any { it.result.outcome == Outcome.SKIPPED })
        assertFalse(runner.calls.any { it.args.contains("flash") })
    }

    @Test
    fun `cancelled flash confirmation is cancelled and never writes`() {
        Fixtures.fakeElf(project)
        val report = run("flash") { false }
        assertEquals(Outcome.CANCELLED, report.finalOutcome)
        assertTrue(report.message.contains("已取消"))
        assertFalse(runner.calls.any { it.args.contains("flash") })
    }

    @Test
    fun `flash aborts when the elf changed after confirmation`() {
        val elf = Fixtures.fakeElf(project, content = "before")
        val report = run("flash") { summary ->
            assertEquals(64, summary.elfSha256.length)
            Files.writeString(elf, "after")
            true
        }
        assertEquals(Outcome.FAILED, report.finalOutcome)
        assertTrue(report.message.contains("变化"))
        assertFalse(runner.calls.any { it.args.contains("flash") })
    }

    @Test
    fun `flash runs only after confirmation and finishes once`() {
        Fixtures.fakeElf(project, content = "confirmed")
        val finished = mutableListOf<TaskReport>()
        val states = mutableListOf<TaskState>()
        val listener = object : TaskListener {
            override fun onState(state: TaskState, detail: String) {
                states += state
            }

            override fun onFinished(report: TaskReport) {
                finished += report
            }
        }
        val report = coordinator.run(operation("flash"), listener, confirmFlash = { summary ->
            assertEquals("ST-Link", summary.config.probeId.displayName)
            assertTrue(summary.elfBytes > 0)
            true
        })
        assertEquals(Outcome.SUCCESS, report.finalOutcome)
        assertEquals(1, finished.size)
        assertEquals(report, finished.single())
        assertTrue(states.contains(TaskState.WAITING_FOR_FLASH_CONFIRM))
        assertTrue(states.contains(TaskState.FLASHING))
        assertEquals(TaskState.SUCCEEDED, states.last())
        val flash = runner.calls.last()
        assertTrue(flash.args.contains("flash"))
        assertEquals(io.github.gd32assistant.domain.HardwareEffect.WRITE_FLASH, flash.hardwareEffect)
        assertTrue(report.message.contains("烧录完成"))
    }

    @Test
    fun `confirmation holds the task gate and a second mutation is rejected`() {
        Fixtures.fakeElf(project)
        val confirmStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val thread = Thread {
            coordinator.run(operation("flash"), TaskListener.NOOP, confirmFlash = {
                confirmStarted.countDown()
                release.await(5, TimeUnit.SECONDS)
                true
            })
        }
        thread.start()
        assertTrue(confirmStarted.await(5, TimeUnit.SECONDS))
        assertTrue(coordinator.isBusy())
        try {
            coordinator.run(operation("clean"))
            fail("expected TaskBusyException")
        } catch (e: TaskBusyException) {
            assertTrue(e.message!!.contains("已有任务"))
        }
        release.countDown()
        thread.join(5000)
        assertFalse(coordinator.isBusy())
    }

    @Test
    fun `sub-step success never produces an early terminal event`() {
        Fixtures.fakeElf(project)
        val finished = AtomicInteger()
        val states = mutableListOf<TaskState>()
        coordinator.run(
            operation("build"),
            object : TaskListener {
                override fun onState(state: TaskState, detail: String) {
                    states += state
                }

                override fun onFinished(report: TaskReport) {
                    finished.incrementAndGet()
                }
            },
        )
        val terminalStates = states.filter {
            it in setOf(TaskState.SUCCEEDED, TaskState.FAILED, TaskState.CANCELLED, TaskState.TIMED_OUT, TaskState.SKIPPED)
        }
        assertEquals(1, terminalStates.size)
        assertEquals(1, finished.get())
    }

    @Test
    fun `cancelled process ends the pipeline with cancelled`() {
        runner.handler = { spec -> runner.cancelled(spec) }
        val report = run("build")
        assertEquals(Outcome.CANCELLED, report.finalOutcome)
        assertEquals(1, runner.calls.size)
    }

    @Test
    fun `state transitions are reported to the listener`() {
        Fixtures.fakeElf(project)
        val states = mutableListOf<TaskState>()
        coordinator.run(operation("build"), object : TaskListener {
            override fun onState(state: TaskState, detail: String) {
                states += state
            }
        })
        assertTrue(states.contains(TaskState.CONFIGURING))
        assertTrue(states.contains(TaskState.BUILDING))
        assertEquals(TaskState.SUCCEEDED, states.last())
    }

    @Test
    fun `log directory is created for a task`() {
        Fixtures.fakeElf(project)
        run("build")
        assertTrue(Files.isDirectory(project.resolve(".gd32/logs")))
    }

    @Test
    fun `repeated tasks are allowed after completion`() {
        Fixtures.fakeElf(project)
        repeat(3) {
            val report = run("build")
            assertEquals(Outcome.SUCCESS, report.finalOutcome)
        }
        assertEquals(6, runner.calls.size)
    }

    @Test
    fun `cancelled task does not leak busy state`() {
        val seen = AtomicInteger()
        runner.handler = { spec ->
            seen.incrementAndGet()
            coordinator.cancel()
            runner.cancelled(spec)
        }
        val report = run("build")
        assertEquals(Outcome.CANCELLED, report.finalOutcome)
        assertFalse(coordinator.isBusy())
        assertEquals(1, seen.get())
    }

    @Test
    fun `unknown task id is rejected by the registry`() {
        try {
            TaskRegistry.require("no-such-task")
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("unknown task id"))
        }
    }

    @Test
    fun `external cancellation before execution starts no commands`() {
        val report = coordinator.run(operation("build"), isCancelled = { true })
        assertEquals(Outcome.CANCELLED, report.finalOutcome)
        assertTrue(runner.calls.isEmpty())
        assertFalse(coordinator.isBusy())
    }

    @Test
    fun `external cancellation between steps does not start a build`() {
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        runner.handler = { spec -> cancelled.set(true); runner.success(spec) }
        val report = coordinator.run(operation("build"), isCancelled = cancelled::get)
        assertEquals(Outcome.CANCELLED, report.finalOutcome)
        assertEquals(1, runner.calls.size)
        assertFalse(coordinator.isBusy())
    }

    @Test
    fun `external cancellation reaches an executing process`() {
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val processRunner = object : io.github.gd32assistant.execution.ProcessRunner {
            override fun run(spec: io.github.gd32assistant.domain.CommandSpec, logFile: java.nio.file.Path?,
                             onOutput: ((String) -> Unit)?, isCancelled: () -> Boolean): io.github.gd32assistant.domain.CommandResult {
                cancelled.set(true)
                assertTrue("progress indicator cancellation must reach the process watchdog", isCancelled())
                return runner.cancelled(spec)
            }
        }
        val task = TaskCoordinator(runner = processRunner, logDirectory = project.resolve("logs"))
        val report = task.run(operation("build"), isCancelled = cancelled::get)
        assertEquals(Outcome.CANCELLED, report.finalOutcome)
        assertFalse(task.isBusy())
    }
}
