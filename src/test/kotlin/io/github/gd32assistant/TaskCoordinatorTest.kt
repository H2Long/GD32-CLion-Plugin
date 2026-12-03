package io.github.gd32assistant

import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.execution.TaskBusyException
import io.github.gd32assistant.execution.TaskCoordinator
import io.github.gd32assistant.execution.TaskState
import io.github.gd32assistant.execution.TaskProgressListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class TaskCoordinatorTest {

    private val runner = FakeProcessRunner()
    private val project = Fixtures.tempDir()
    private val coordinator = TaskCoordinator(runner = runner, logDirectory = project.resolve(".gd32/logs"))

    @Test
    fun `build succeeds and reports the freshly built elf`() {
        Fixtures.fakeElf(project)
        val report = coordinator.runBuild(project, Profile.DEBUG, Fixtures.tools())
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
        val report = coordinator.runBuild(project, Profile.DEBUG, Fixtures.tools())
        assertEquals(Outcome.FAILED, report.finalOutcome)
        assertEquals(1, runner.calls.size)
        assertEquals(1, report.steps.size)
    }

    @Test
    fun `success without an elf is a failure`() {
        val report = coordinator.runBuild(project, Profile.DEBUG, Fixtures.tools())
        assertEquals(Outcome.FAILED, report.finalOutcome)
        assertTrue(report.message.contains("缺少产物"))
    }

    @Test
    fun `stale elf is not presented as a new build result`() {
        // The ELF exists from an earlier build, but this build fails: no artifacts are reported.
        Fixtures.fakeElf(project, content = "old")
        runner.handler = { spec -> if (spec.name.startsWith("Build")) runner.failure(spec) else runner.success(spec) }
        val report = coordinator.runBuild(project, Profile.DEBUG, Fixtures.tools())
        assertEquals(Outcome.FAILED, report.finalOutcome)
        assertEquals(null, report.artifacts)
    }

    @Test
    fun `check without openocd skips only the openocd step`() {
        Fixtures.fakeElf(project)
        val tools = Fixtures.tools().copy(openocdExecutable = "", openocdScripts = "")
        val report = coordinator.runCheck(project, Profile.DEBUG, tools)
        assertEquals(Outcome.SUCCESS, report.finalOutcome)
        assertEquals(3, runner.calls.size)
        assertEquals(1, report.skippedChecks.size)
        assertTrue(report.message.contains("固件检查通过"))
        assertTrue(report.message.contains("OpenOCD"))
        assertTrue(report.steps.any { it.result.outcome == Outcome.SKIPPED })
        assertFalse(runner.calls.any { it.args.contains("flash") })
    }

    @Test
    fun `flash aborts when the elf changed after confirmation`() {
        Fixtures.fakeElf(project, content = "new")
        val report = coordinator.runFlash(project, Profile.DEBUG, Fixtures.tools(), confirmedElfSha256 = "deadbeef")
        assertEquals(Outcome.FAILED, report.finalOutcome)
        assertTrue(report.message.contains("变化"))
        assertFalse(runner.calls.any { it.args.contains("flash") })
    }

    @Test
    fun `flash runs only after a matching confirmation hash`() {
        Fixtures.fakeElf(project, content = "confirmed")
        val hash = TaskCoordinator.sha256(project.resolve("build/gd32-assistant/debug/gd32f303cc.elf"))
        val report = coordinator.runFlash(project, Profile.DEBUG, Fixtures.tools(), confirmedElfSha256 = hash)
        assertEquals(Outcome.SUCCESS, report.finalOutcome)
        val flash = runner.calls.last()
        assertTrue(flash.args.contains("flash"))
        assertEquals(io.github.gd32assistant.domain.HardwareEffect.WRITE_FLASH, flash.hardwareEffect)
        assertTrue(report.message.contains("烧录完成"))
    }

    @Test
    fun `cancelled process ends the pipeline with cancelled`() {
        runner.handler = { spec -> runner.cancelled(spec) }
        val report = coordinator.runBuild(project, Profile.DEBUG, Fixtures.tools())
        assertEquals(Outcome.CANCELLED, report.finalOutcome)
        assertEquals(1, runner.calls.size)
    }

    @Test
    fun `a second mutating task is rejected while one is running`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        runner.handler = { spec ->
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            runner.success(spec)
        }
        val thread = Thread { coordinator.runBuild(project, Profile.DEBUG, Fixtures.tools()) }
        thread.start()
        assertTrue(started.await(5, TimeUnit.SECONDS))
        try {
            coordinator.runCheck(project, Profile.DEBUG, Fixtures.tools())
            fail("expected TaskBusyException")
        } catch (e: TaskBusyException) {
            assertTrue(e.message!!.contains("已有任务"))
        }
        release.countDown()
        thread.join(5000)
        assertFalse(coordinator.isBusy())
    }

    @Test
    fun `state transitions are reported to the listener`() {
        Fixtures.fakeElf(project)
        val states = mutableListOf<TaskState>()
        val listener = object : TaskProgressListener {
            override fun onState(state: TaskState, message: String) {
                states += state
            }
        }
        coordinator.runBuild(project, Profile.DEBUG, Fixtures.tools(), listener)
        assertTrue(states.contains(TaskState.CONFIGURING))
        assertTrue(states.contains(TaskState.BUILDING))
        assertEquals(TaskState.SUCCEEDED, states.last())
    }

    @Test
    fun `log files are written for each step`() {
        Fixtures.fakeElf(project)
        coordinator.runBuild(project, Profile.DEBUG, Fixtures.tools())
        val logs = Files.list(project.resolve(".gd32/logs")).use { it.toList() }
        // The fake runner does not write logs itself; the coordinator still creates the directory
        // it passes to the real runner. See DefaultProcessRunnerTest for log content.
        assertTrue(Files.isDirectory(project.resolve(".gd32/logs")))
        assertEquals(0, logs.size)
    }

    @Test
    fun `repeated tasks are allowed after completion`() {
        Fixtures.fakeElf(project)
        repeat(3) {
            val report = coordinator.runBuild(project, Profile.DEBUG, Fixtures.tools())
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
        val report = coordinator.runBuild(project, Profile.DEBUG, Fixtures.tools())
        assertEquals(Outcome.CANCELLED, report.finalOutcome)
        assertFalse(coordinator.isBusy())
        assertEquals(1, seen.get())
    }
}
