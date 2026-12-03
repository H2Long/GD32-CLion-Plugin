package io.github.gd32assistant

import io.github.gd32assistant.domain.CommandSpec
import io.github.gd32assistant.execution.ProcessRunner
import io.github.gd32assistant.tools.CheckStatus
import io.github.gd32assistant.tools.ToolDetector
import io.github.gd32assistant.tools.ToolchainSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

class ToolDetectorTest {

    /** Fake runner: answers version probes without spawning anything. */
    private class ScriptedRunner(val answers: Map<String, String>) : ProcessRunner {
        val calls = mutableListOf<CommandSpec>()

        override fun run(
            spec: CommandSpec,
            logFile: Path?,
            onOutput: ((String) -> Unit)?,
            isCancelled: () -> Boolean,
        ): io.github.gd32assistant.domain.CommandResult {
            calls += spec
            val key = listOf(spec.executable) + spec.args
            val output = answers.entries.firstOrNull { (prefix, _) ->
                key.joinToString(" ").contains(prefix)
            }?.value ?: ""
            return io.github.gd32assistant.domain.CommandResult(
                spec = spec,
                exitCode = if (output.isEmpty()) 1 else 0,
                outcome = if (output.isEmpty()) io.github.gd32assistant.domain.Outcome.FAILED else io.github.gd32assistant.domain.Outcome.SUCCESS,
                startedAtMillis = 0,
                durationMillis = 1,
                logPath = "",
                boundedTail = output,
            )
        }
    }

    private fun toolFiles(): Map<String, String> {
        val root = Fixtures.tempDir("tools ")
        val files = mutableMapOf<String, String>()
        fun touch(name: String): String {
            val path = root.resolve(name)
            Files.createDirectories(path.parent)
            Files.writeString(path, "#!/bin/sh\n")
            path.toFile().setExecutable(true)
            return path.toString()
        }
        files["cmake"] = touch("bin/cmake")
        files["ctest"] = touch("bin/ctest")
        files["ninja"] = touch("bin/ninja")
        files["python"] = touch("bin/python3")
        files["gcc"] = touch("gcc/bin/arm-none-eabi-gcc")
        files["gdb"] = touch("gcc/bin/arm-none-eabi-gdb")
        files["openocd"] = touch("bin/openocd")
        val scripts = Files.createDirectories(root.resolve("openocd-scripts"))
        for (relative in listOf("target/stm32f1x.cfg", "interface/stlink.cfg", "interface/cmsis-dap.cfg")) {
            Files.createDirectories(scripts.resolve(relative).parent)
            Files.writeString(scripts.resolve(relative), "#")
        }
        files["scripts"] = scripts.toString()
        files["libc"] = touch("gcc/arm-none-eabi/lib/libc.a")
        files["nano"] = touch("gcc/lib/nano.specs")
        files["nosys"] = touch("gcc/lib/nosys.specs")
        return files
    }

    private fun toolchain(files: Map<String, String>) = ToolchainSnapshot(
        cmakeExecutable = files.getValue("cmake"),
        ctestExecutable = files.getValue("ctest"),
        ninjaExecutable = files.getValue("ninja"),
        pythonExecutable = files.getValue("python"),
        armGccRoot = Path.of(files.getValue("gcc")).parent.parent.toString(),
        armGdbExecutable = files.getValue("gdb"),
        openocdExecutable = files.getValue("openocd"),
        openocdScripts = files.getValue("scripts"),
    )

    private fun goodAnswers(files: Map<String, String>): Map<String, String> = mapOf(
        "${files.getValue("cmake")} --version" to "cmake version 3.28.1",
        "${files.getValue("ctest")} --version" to "ctest version 3.28.1",
        "${files.getValue("ninja")} --version" to "1.12.1",
        "${files.getValue("python")} --version" to "Python 3.14.4",
        "${files.getValue("gcc")} -dumpmachine" to "arm-none-eabi",
        "${files.getValue("gcc")} --version" to "arm-none-eabi-gcc (GNU Tools for STM32) 14.3.1",
        "${files.getValue("gcc")} -print-file-name=libc.a" to files.getValue("libc"),
        "${files.getValue("gcc")} -print-file-name=nano.specs" to files.getValue("nano"),
        "${files.getValue("gcc")} -print-file-name=nosys.specs" to files.getValue("nosys"),
        "${files.getValue("gdb")} --version" to "GNU gdb (Arm GNU Toolchain) 14.3.1",
        "${files.getValue("openocd")} --version" to "Open On-Chip Debugger 0.12.0",
    )

    @Test
    fun `all tools configured and valid`() {
        val files = toolFiles()
        val report = ToolDetector(ScriptedRunner(goodAnswers(files))).detect(toolchain(files))
        assertTrue(report.canBuild)
        assertTrue(report.canFlash)
        assertTrue(report.canDebug)
        assertTrue(report.checks.all { it.status == CheckStatus.PASS || it.status == CheckStatus.WARNING })
    }

    @Test
    fun `host gcc is rejected even when the executable name looks right`() {
        val files = toolFiles()
        val answers = goodAnswers(files).toMutableMap()
        answers["${files.getValue("gcc")} -dumpmachine"] = "x86_64-pc-linux-gnu"
        val report = ToolDetector(ScriptedRunner(answers)).detect(toolchain(files))
        assertEquals(CheckStatus.INCOMPATIBLE, report.statusOf("arm-gcc"))
        assertFalse(report.canBuild)
    }

    @Test
    fun `old cmake is rejected because presets v6 needs 3_25`() {
        val files = toolFiles()
        val answers = goodAnswers(files).toMutableMap()
        answers["${files.getValue("cmake")} --version"] = "cmake version 3.24.4"
        val report = ToolDetector(ScriptedRunner(answers)).detect(toolchain(files))
        assertEquals(CheckStatus.INCOMPATIBLE, report.statusOf("cmake"))
        assertFalse(report.canBuild)
    }

    @Test
    fun `missing openocd does not block building`() {
        val files = toolFiles()
        val tools = toolchain(files).copy(openocdExecutable = "", openocdScripts = "")
        val report = ToolDetector(ScriptedRunner(goodAnswers(files))).detect(tools)
        assertTrue(report.canBuild)
        assertFalse(report.canFlash)
        assertFalse(report.canDebug)
        assertEquals(CheckStatus.MISSING, report.statusOf("openocd"))
        assertEquals(CheckStatus.SKIPPED, report.statusOf("openocd-scripts"))
    }

    @Test
    fun `missing gdb keeps build but reports debug limitation`() {
        val files = toolFiles()
        Files.deleteIfExists(Path.of(files.getValue("gdb")))
        val tools = toolchain(files).copy(armGdbExecutable = "")
        val report = ToolDetector(ScriptedRunner(goodAnswers(files))).detect(tools)
        assertTrue(report.canBuild)
        assertFalse(report.canDebug)
        assertEquals(CheckStatus.MISSING, report.statusOf("arm-gdb"))
        assertTrue(report.checks.first { it.id == "arm-gdb" }.detail.contains("图形调试不可用"))
    }

    @Test
    fun `esp32 openocd is a warning with an explanation`() {
        val files = toolFiles()
        val answers = goodAnswers(files).toMutableMap()
        answers["${files.getValue("openocd")} --version"] = "Open On-Chip Debugger v0.12.0-esp32-20260304"
        val report = ToolDetector(ScriptedRunner(answers)).detect(toolchain(files))
        assertEquals(CheckStatus.WARNING, report.statusOf("openocd"))
        assertTrue(report.checks.first { it.id == "openocd" }.detail.contains("ESP32"))
    }

    @Test
    fun `missing newlib runtime is reported`() {
        val files = toolFiles()
        val answers = goodAnswers(files).toMutableMap()
        answers["${files.getValue("gcc")} -print-file-name=libc.a"] = "libc.a"
        val report = ToolDetector(ScriptedRunner(answers)).detect(toolchain(files))
        assertEquals(CheckStatus.INCOMPATIBLE, report.statusOf("arm-gcc"))
        assertTrue(report.checks.first { it.id == "arm-gcc" }.detail.contains("libc.a"))
    }

    @Test
    fun `missing openocd scripts are reported`() {
        val files = toolFiles()
        val tools = toolchain(files).copy(openocdScripts = "/definitely/missing/scripts")
        val report = ToolDetector(ScriptedRunner(goodAnswers(files))).detect(tools)
        assertEquals(CheckStatus.MISSING, report.statusOf("openocd-scripts"))
        assertFalse(report.canFlash)
    }

    @Test
    fun `missing executable path never triggers a probe process`() {
        val files = toolFiles()
        val runner = ScriptedRunner(goodAnswers(files))
        val tools = toolchain(files).copy(cmakeExecutable = "/missing/cmake")
        val report = ToolDetector(runner).detect(tools)
        assertEquals(CheckStatus.MISSING, report.statusOf("cmake"))
        assertFalse(runner.calls.any { it.executable == "/missing/cmake" })
    }

    @Test
    fun `version comparison handles patch levels`() {
        assertEquals(0, ToolDetector.compareVersions("3.25", "3.25.0"))
        assertTrue(ToolDetector.compareVersions("3.24.9", "3.25") < 0)
        assertTrue(ToolDetector.compareVersions("3.26.1", "3.25") > 0)
        assertTrue(ToolDetector.compareVersions("14.3.1", "10.3") > 0)
    }
}
