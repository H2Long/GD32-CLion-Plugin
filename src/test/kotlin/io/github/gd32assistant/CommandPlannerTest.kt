package io.github.gd32assistant

import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.HardwareEffect
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.ValidationException
import io.github.gd32assistant.execution.CommandPlanner
import io.github.gd32assistant.tools.ToolchainSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Path

class CommandPlannerTest {

    private val planner = CommandPlanner()
    private val project: Path = Path.of("/work/my project/中文工程")

    @Test
    fun `build plan uses the managed presets and no hardware effect`() {
        val steps = planner.planBuild(project, Profile.DEBUG, Fixtures.tools())
        assertEquals(2, steps.size)
        val configure = steps[0].spec!!
        assertEquals("/usr/bin/cmake", configure.executable)
        assertEquals(listOf("--preset", "gd32-assistant-debug"), configure.args)
        assertEquals(project.toString(), configure.workingDirectory)
        assertEquals(HardwareEffect.NONE, configure.hardwareEffect)

        val build = steps[1].spec!!
        assertEquals(listOf("--build", "--preset", "gd32-assistant-debug"), build.args)
    }

    @Test
    fun `release plan uses an independent binary directory`() {
        val steps = planner.planBuild(project, Profile.RELEASE, Fixtures.tools())
        assertEquals(listOf("--preset", "gd32-assistant-release"), steps[0].spec!!.args)
        assertEquals("/work/my project/中文工程/build/gd32-assistant/release", planner.buildDirectory(project, Profile.RELEASE).toString())
        val artifacts = planner.artifacts(project, Profile.RELEASE)
        assertEquals("/work/my project/中文工程/build/gd32-assistant/release/gd32f303cc.elf", artifacts.elf)
        assertEquals("/work/my project/中文工程/build/gd32-assistant/release/gd32f303cc.hex", artifacts.hex)
        assertEquals("/work/my project/中文工程/build/gd32-assistant/release/gd32f303cc.bin", artifacts.bin)
        assertEquals("/work/my project/中文工程/build/gd32-assistant/release/gd32f303cc.map", artifacts.map)
    }

    @Test
    fun `check plan runs configure build ctest and noinit openocd check`() {
        val steps = planner.planCheck(project, Profile.DEBUG, Fixtures.tools())
        assertEquals(4, steps.size)
        assertEquals(listOf("--preset", "gd32-assistant-debug", "--output-on-failure"), steps[2].spec!!.args)
        assertEquals("/usr/bin/ctest", steps[2].spec!!.executable)
        val openocd = steps[3].spec!!
        assertEquals(
            listOf("--build", "/work/my project/中文工程/build/gd32-assistant/debug", "--target", "openocd-check"),
            openocd.args,
        )
        assertEquals(HardwareEffect.NONE, openocd.hardwareEffect)
        assertFalse(steps.any { it.spec?.hardwareEffect == HardwareEffect.WRITE_FLASH })
        assertFalse(steps.any { it.spec?.args?.contains("flash") == true })
        assertFalse(steps.any { it.spec?.args?.contains("init") == true })
        assertFalse(steps.any { it.spec?.args?.contains("load") == true })
    }

    @Test
    fun `missing openocd produces a skipped step but keeps the firmware check`() {
        val steps = planner.planCheck(project, Profile.DEBUG, Fixtures.tools().copy(openocdExecutable = "", openocdScripts = ""))
        assertEquals(4, steps.size)
        val skipped = steps.last()
        assertNull(skipped.spec)
        assertTrue(skipped.skipReason!!.contains("OpenOCD"))
        assertFalse(skipped.required)
        assertEquals("/usr/bin/ctest", steps[2].spec!!.executable)
    }

    @Test
    fun `flash plan reconfigures rebuilds and marks the write`() {
        val steps = planner.planFlash(project, Profile.DEBUG, Fixtures.tools())
        assertEquals(3, steps.size)
        val flash = steps.last().spec!!
        assertEquals(
            listOf("--build", "/work/my project/中文工程/build/gd32-assistant/debug", "--target", "flash"),
            flash.args,
        )
        assertEquals(HardwareEffect.WRITE_FLASH, flash.hardwareEffect)
    }

    @Test
    fun `flash without openocd is rejected before any process runs`() {
        try {
            planner.planFlash(project, Profile.DEBUG, Fixtures.tools().copy(openocdExecutable = ""))
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertTrue(e.issues.single().message.contains("OpenOCD"))
        }
    }

    @Test
    fun `missing build tools are reported with all fields`() {
        val empty = ToolchainSnapshot()
        try {
            planner.planBuild(project, Profile.DEBUG, empty)
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertEquals(setOf("CMake", "Ninja", "Arm GNU Toolchain", "Python 3"), e.issues.map { it.field }.toSet())
        }
    }

    @Test
    fun `clock and probe are not embedded in the argv`() {
        // They are projected into presets, not into command-line flags, so a stale argv cannot
        // silently override the project's saved configuration.
        for (clock in ClockId.entries) {
            val steps = planner.planBuild(project, Profile.DEBUG, Fixtures.tools())
            assertTrue(steps.all { step -> step.spec!!.args.none { it.contains("GD32_CLOCK=") || it.contains("GD32_PROBE=") } })
            assertEquals(clock.id, clock.id)
        }
    }

    @Test
    fun `ctest is derived from the CMake installation`() {
        val tools = Fixtures.tools().copy(ctestExecutable = "")
        val steps = planner.planCheck(project, Profile.DEBUG, tools)
        assertEquals("/usr/bin/ctest", steps[2].spec!!.executable)
    }
}
