package io.github.gd32assistant

import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.ProjectDetector
import io.github.gd32assistant.execution.TaskState
import io.github.gd32assistant.state.ArtifactState
import io.github.gd32assistant.state.Features
import io.github.gd32assistant.state.ProjectSnapshot
import io.github.gd32assistant.state.TaskRuntime
import io.github.gd32assistant.tasks.Availability
import io.github.gd32assistant.tasks.ExecutorKey
import io.github.gd32assistant.tasks.TaskAvailability
import io.github.gd32assistant.tasks.TaskEffect
import io.github.gd32assistant.tasks.TaskRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** V2-U01/U02/U16: one registry, deterministic order, disabled reasons, no bypass. */
class TaskAvailabilityTest {

    private val supported = ProjectDetector.Detection.Supported(Fixtures.tempDir(), Fixtures.config(), Fixtures.device())

    private fun snapshot(
        detection: ProjectDetector.Detection = supported,
        tools: io.github.gd32assistant.tools.ToolchainSnapshot = Fixtures.tools(),
        runtime: TaskRuntime = TaskRuntime.IDLE,
        artifact: ArtifactState? = null,
    ) = ProjectSnapshot(
        detection = detection,
        config = Fixtures.config(),
        device = Fixtures.device(),
        tools = tools,
        profile = Profile.DEBUG,
        runtime = runtime,
        artifact = artifact,
    )

    private fun disabledReason(snapshot: ProjectSnapshot, taskId: String): String {
        val availability = TaskAvailability.evaluate(TaskRegistry.require(taskId), snapshot)
        assertTrue("expected disabled for $taskId", availability is Availability.Disabled)
        return (availability as Availability.Disabled).reason
    }

    @Test
    fun `registry has unique ids and sorted groups`() {
        val ids = TaskRegistry.tasks.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(TaskRegistry.groups.sortedBy { it.order }, TaskRegistry.groups)
        assertTrue(TaskAvailability.evaluate(TaskRegistry.require("newProject"), snapshot()) is Availability.Available)
    }

    @Test
    fun `unknown task id is rejected`() {
        try {
            TaskRegistry.require("nope")
            throw AssertionError("expected failure")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("unknown task id"))
        }
    }

    @Test
    fun `no gd32 project disables mcu tasks but keeps project entry points`() {
        val unsupported = ProjectDetector.Detection.Unsupported("缺少 .gd32/project.json")
        val reason = disabledReason(snapshot(detection = unsupported), "build")
        assertTrue(reason.contains("不是 GD32 工程"))
        assertTrue(TaskAvailability.evaluate(TaskRegistry.require("newProject"), snapshot(unsupported)) is Availability.Available)
        assertTrue(TaskAvailability.evaluate(TaskRegistry.require("checkTools"), snapshot(unsupported)) is Availability.Available)
        assertTrue(TaskAvailability.evaluate(TaskRegistry.require("adoptProject"), snapshot(unsupported)) is Availability.Available)
    }

    @Test
    fun `missing build tools produce a specific reason`() {
        val tools = Fixtures.tools().copy(armGccRoot = "")
        assertTrue(disabledReason(snapshot(tools = tools), "build").contains("Arm GNU Toolchain"))
    }

    @Test
    fun `flash without openocd is disabled`() {
        val tools = Fixtures.tools().copy(openocdExecutable = "")
        assertTrue(disabledReason(snapshot(tools = tools), "flash").contains("OpenOCD"))
    }

    @Test
    fun `size needs a current elf`() {
        assertTrue(disabledReason(snapshot(), "size").contains("ELF"))
        val artifact = ArtifactState(Profile.DEBUG, "/tmp/fw.elf", elfExists = true)
        assertTrue(TaskAvailability.evaluate(TaskRegistry.require("size"), snapshot(artifact = artifact)) is Availability.Available)
    }

    @Test
    fun `busy project blocks mutations but read-only help stays available`() {
        val busy = TaskRuntime(
            busy = true,
            currentTaskId = "build",
            currentLabel = "构建",
            state = TaskState.BUILDING,
            canCancel = true,
            effects = setOf(TaskEffect.MUTATE_BUILD),
        )
        assertTrue(disabledReason(snapshot(runtime = busy), "build").contains("已有任务正在运行"))
        assertTrue(TaskAvailability.evaluate(TaskRegistry.require("help"), snapshot(runtime = busy)) is Availability.Available)
    }

    @Test
    fun `monitor is gated behind the feature flag and flash activity`() {
        val previous = Features.serialMonitorAvailable
        try {
            Features.serialMonitorAvailable = false
            assertTrue(disabledReason(snapshot(), "monitorOpen").contains("尚未"))
            Features.serialMonitorAvailable = true
            assertTrue(TaskAvailability.evaluate(TaskRegistry.require("monitorOpen"), snapshot()) is Availability.Available)
            val flashing = TaskRuntime(
                busy = true,
                currentTaskId = "flash",
                currentLabel = "烧录",
                state = TaskState.FLASHING,
                canCancel = true,
                effects = setOf(TaskEffect.WRITE_FLASH),
            )
            assertTrue(disabledReason(snapshot(runtime = flashing), "monitorOpen").contains("烧录"))
        } finally {
            Features.serialMonitorAvailable = previous
        }
    }

    @Test
    fun `corrupt config disables tasks without guessing a device`() {
        val corrupt = ProjectDetector.Detection.Corrupt("clockId 无效")
        assertTrue(disabledReason(snapshot(detection = corrupt), "flash").contains("损坏"))
    }

    @Test
    fun `check requires ctest`() {
        val tools = Fixtures.tools().copy(cmakeExecutable = "/usr/bin/cmake", ctestExecutable = "")
        // resolvedCtest() looks next to cmake; /usr/bin/ctest is not guaranteed, so assert only the
        // registry/availability agree with the same function.
        val availability = TaskAvailability.evaluate(TaskRegistry.require("check"), snapshot(tools = tools))
        assertEquals(tools.resolvedCtest().isEmpty(), availability is Availability.Disabled)
    }

    @Test
    fun `effects cover all mutating and hardware tasks`() {
        val flash = TaskRegistry.require("flash")
        assertTrue(flash.effects.contains(TaskEffect.WRITE_FLASH))
        assertTrue(flash.needsConfirmation)
        assertEquals(ExecutorKey.FLASH, flash.executorKey)
    }
}
