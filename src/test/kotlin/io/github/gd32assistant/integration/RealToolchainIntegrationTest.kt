package io.github.gd32assistant.integration

import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.ProbeId
import io.github.gd32assistant.domain.ProjectConfigStore
import io.github.gd32assistant.Fixtures
import io.github.gd32assistant.analysis.FirmwareSizeAnalyzer
import io.github.gd32assistant.execution.TaskOperation
import io.github.gd32assistant.tasks.TaskRegistry
import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.execution.CommandPlanner
import io.github.gd32assistant.execution.DefaultProcessRunner
import io.github.gd32assistant.execution.TaskCoordinator
import io.github.gd32assistant.template.ProjectGenerator
import io.github.gd32assistant.template.ResourceTemplateSource
import io.github.gd32assistant.tools.AutoDetect
import io.github.gd32assistant.tools.ToolchainSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * Real-toolchain integration tests (no hardware). Disabled by default; run with:
 *
 *     ./gradlew test -Pgd32Integration=true
 *
 * Each test generates a project from the packaged plugin resources (never from the reference
 * checkout) and then runs the real CMake / Ninja / Arm GCC / CTest / OpenOCD programs.
 */
class RealToolchainIntegrationTest {

    private val enabled = System.getProperty("gd32.integration") == "true"
    private val runner = DefaultProcessRunner()
    private val planner = CommandPlanner()
    private val generator = ProjectGenerator(ResourceTemplateSource("gd32f303cc-v1"))

    private lateinit var tools: ToolchainSnapshot
    private lateinit var workRoot: Path

    @Before
    fun setUp() {
        assumeTrue("real-toolchain integration tests are disabled (use -Pgd32Integration=true)", enabled)
        tools = resolveTools()
        workRoot = Files.createTempDirectory("gd32 集成 测试 ").toAbsolutePath()
    }

    private fun resolveTools(): ToolchainSnapshot {
        val auto = AutoDetect.suggest()
        return ToolchainSnapshot(
            cmakeExecutable = auto.cmakeExecutable.ifEmpty { "/usr/bin/cmake" },
            ctestExecutable = auto.ctestExecutable,
            ninjaExecutable = auto.ninjaExecutable.ifEmpty { "/usr/bin/ninja" },
            pythonExecutable = auto.pythonExecutable.ifEmpty { "/usr/bin/python3" },
            armGccRoot = auto.armGccRoot.ifEmpty { "/opt/st/stm32cubeclt_1.21.0/GNU-tools-for-STM32" },
            armGdbExecutable = auto.armGdbExecutable,
            openocdExecutable = "/usr/bin/openocd",
            openocdScripts = "/usr/share/openocd/scripts",
        )
    }

    private fun generate(
        name: String,
        clock: ClockId = ClockId.IRC8M,
        probe: ProbeId = ProbeId.STLINK,
    ): Path {
        val request = ProjectGenerator.Request(
            projectName = name,
            parentDirectory = workRoot,
            config = io.github.gd32assistant.domain.ProjectConfig(
                templateId = "gd32f303cc-v1",
                deviceId = "gd32f303cct6",
                clockId = clock,
                probeId = probe,
            ),
            tools = tools,
        )
        return generator.generate(request).projectRoot
    }

    private fun coordinatorFor(projectRoot: Path) =
        TaskCoordinator(planner = planner, runner = runner, logDirectory = projectRoot.resolve(".gd32/logs"))

    private fun assertArtifacts(projectRoot: Path, profile: Profile) {
        val artifacts = planner.artifacts(projectRoot, profile)
        for (path in listOf(artifacts.elf, artifacts.hex, artifacts.bin, artifacts.map)) {
            assertTrue("missing artifact: $path", Files.isRegularFile(Path.of(path)))
        }
        val elfHeader = Files.readAllBytes(Path.of(artifacts.elf)).take(4).map { it.toInt() and 0xff }
        assertEquals(listOf(0x7f, 0x45, 0x4c, 0x46), elfHeader)
    }

    @Test
    fun `every bundled chip builds with its own memory layout and both probes parse`() {
        for (device in io.github.gd32assistant.domain.DeviceRepository.fromResources().all()) {
            for (probe in ProbeId.entries) {
                val config = Fixtures.config(probe = probe).copy(deviceId = device.id)
                val projectRoot = generator.generate(ProjectGenerator.Request(
                    "${device.id} ${probe.id}", workRoot, config, tools,
                )).projectRoot
                val check = coordinatorFor(projectRoot).runCheck(projectRoot, Profile.DEBUG, tools)
                assertEquals("${device.id}/${probe.id}: ${check.message}", Outcome.SUCCESS, check.finalOutcome)
                val elf = Path.of(planner.artifacts(projectRoot, Profile.DEBUG).elf)
                val size = FirmwareSizeAnalyzer().analyze(elf, tools, device).report ?: error("no size report")
                assertEquals(device.flashBytes, size.flashTotal)
                assertEquals(device.ramBytes, size.ramTotal)
                val bin = Files.readAllBytes(Path.of(planner.artifacts(projectRoot, Profile.DEBUG).bin))
                val sp = java.nio.ByteBuffer.wrap(bin).order(java.nio.ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
                assertEquals("initial SP for ${device.id}", device.ramEndExclusive, sp)
                val cfg = Files.readString(projectRoot.resolve("openocd/gd32f303cc.cfg"))
                assertTrue(cfg.contains("set FLASH_SIZE 0x${device.flashBytes.toString(16)}"))
                assertEquals(device.id, (ProjectConfigStore().load(projectRoot) as ProjectConfigStore.LoadResult.Success).config.deviceId)
            }
        }
    }

    @Test
    fun `debug build then board-less check with both CTest entries`() {
        val projectRoot = generate("调试 构建")
        val coordinator = coordinatorFor(projectRoot)

        val build = coordinator.runBuild(projectRoot, Profile.DEBUG, tools)
        assertEquals(build.message, Outcome.SUCCESS, build.finalOutcome)
        assertArtifacts(projectRoot, Profile.DEBUG)

        val check = coordinator.runCheck(projectRoot, Profile.DEBUG, tools)
        assertEquals(check.message, Outcome.SUCCESS, check.finalOutcome)
        val ctestStep = check.steps.first { it.step == "固件布局与源码完整性检查" }
        assertEquals(Outcome.SUCCESS, ctestStep.result.outcome)
        assertEquals(0, ctestStep.result.exitCode)
        // Both CTest entries ran: CTest fails the step if either firmware_layout or
        // vendor_integrity fails.
        assertEquals(Outcome.SUCCESS, ctestStep.result.outcome)
        // The OpenOCD noinit step ran for real (no hardware connection).
        assertTrue(check.steps.any { it.step.contains("OpenOCD") && it.result.outcome == Outcome.SUCCESS })
        assertTrue(check.skippedChecks.isEmpty())
    }

    @Test
    fun `release build uses its own directory`() {
        val projectRoot = generate("release 构建")
        val coordinator = coordinatorFor(projectRoot)
        val build = coordinator.runBuild(projectRoot, Profile.RELEASE, tools)
        assertEquals(build.message, Outcome.SUCCESS, build.finalOutcome)
        assertArtifacts(projectRoot, Profile.RELEASE)
        assertTrue(Files.isDirectory(projectRoot.resolve("build/gd32-assistant/release")))
        assertFalse(Files.exists(projectRoot.resolve("build/gd32-assistant/debug/gd32f303cc.elf")))
    }

    @Test
    fun `all three clock selections build and pass firmware layout`() {
        for (clock in ClockId.entries) {
            val projectRoot = generate("clock ${clock.id}")
            val check = coordinatorFor(projectRoot).runCheck(projectRoot, Profile.DEBUG, tools)
            assertEquals("clock=${clock.id}: ${check.message}", Outcome.SUCCESS, check.finalOutcome)
            assertArtifacts(projectRoot, Profile.DEBUG)
        }
    }

    @Test
    fun `both probes parse their OpenOCD configuration without hardware`() {
        for (probe in ProbeId.entries) {
            val projectRoot = generate("probe ${probe.id}", probe = probe)
            val check = coordinatorFor(projectRoot).runCheck(projectRoot, Profile.DEBUG, tools)
            assertEquals("probe=${probe.id}: ${check.message}", Outcome.SUCCESS, check.finalOutcome)
            val openocdStep = check.steps.last { it.step.contains("OpenOCD") }
            assertEquals(Outcome.SUCCESS, openocdStep.result.outcome)
            assertTrue(openocdStep.result.boundedTail.contains("CONFIG_PARSED_WITHOUT_HARDWARE"))
            assertFalse(openocdStep.result.boundedTail.contains("open failed"))
        }
    }

    @Test
    fun `missing openocd still passes firmware checks and is reported as skipped`() {
        val projectRoot = generate("no openocd")
        val noOcd = tools.copy(openocdExecutable = "", openocdScripts = "")
        val check = coordinatorFor(projectRoot).runCheck(projectRoot, Profile.DEBUG, noOcd)
        assertEquals(check.message, Outcome.SUCCESS, check.finalOutcome)
        assertEquals(1, check.skippedChecks.size)
        assertTrue(check.message.contains("固件检查通过"))
        assertTrue(check.message.contains("OpenOCD"))
    }

    @Test
    fun `a syntax error fails the build and a fix succeeds`() {
        val projectRoot = generate("语法 错误")
        val coordinator = coordinatorFor(projectRoot)
        val mainC = projectRoot.resolve("src/main.c")
        val original = Files.readString(mainC)
        try {
            Files.writeString(mainC, original.replace("int main(void)", "int main(void) { this is not C; }\nint broken(void)"))
            val failed = coordinator.runBuild(projectRoot, Profile.DEBUG, tools)
            assertEquals(Outcome.FAILED, failed.finalOutcome)
            assertFalse(Files.exists(Path.of(planner.artifacts(projectRoot, Profile.DEBUG).elf)))
        } finally {
            Files.writeString(mainC, original)
        }
        val fixed = coordinator.runBuild(projectRoot, Profile.DEBUG, tools)
        assertEquals(fixed.message, Outcome.SUCCESS, fixed.finalOutcome)
        assertArtifacts(projectRoot, Profile.DEBUG)
    }

    private fun operation(taskId: String, projectRoot: Path, tools: ToolchainSnapshot): TaskOperation {
        val config = (ProjectConfigStore().load(projectRoot) as ProjectConfigStore.LoadResult.Success).config
        return TaskOperation(
            definition = TaskRegistry.require(taskId),
            projectRoot = projectRoot,
            config = config,
            device = io.github.gd32assistant.domain.DeviceRepository.fromResources().get(config.deviceId),
            profile = Profile.DEBUG,
            tools = tools,
        )
    }

    @Test
    fun `size analysis matches real elf sections`() {
        val projectRoot = generate("大小 分析")
        val coordinator = coordinatorFor(projectRoot)
        val build = coordinator.runBuild(projectRoot, Profile.DEBUG, tools)
        assertEquals(build.message, Outcome.SUCCESS, build.finalOutcome)
        val result = FirmwareSizeAnalyzer().analyze(
            Path.of(planner.artifacts(projectRoot, Profile.DEBUG).elf),
            tools,
        )
        val report = result.report ?: error(result.error ?: "no report")
        assertEquals(report.textBytes + report.dataBytes, report.flashUsed)
        assertTrue(report.flashUsed > 0)
        assertTrue(report.ramStatic + report.stackReservation <= report.ramTotal)
        assertTrue(report.elfSha256.length == 64)
        assertTrue(report.sections.any { it.name == ".isr_vector" })
        assertTrue(report.format().contains("Flash"))
    }

    @Test
    fun `configure only succeeds without an elf and clean keeps the other profile`() {
        val projectRoot = generate("清理 边界")
        val coordinator = coordinatorFor(projectRoot)
        assertTrue(coordinator.run(operation("configure", projectRoot, tools)).finalOutcome == Outcome.SUCCESS)
        assertFalse(Files.exists(Path.of(planner.artifacts(projectRoot, Profile.DEBUG).elf)))
        assertTrue(coordinator.runBuild(projectRoot, Profile.DEBUG, tools).finalOutcome == Outcome.SUCCESS)
        assertTrue(coordinator.runBuild(projectRoot, Profile.RELEASE, tools).finalOutcome == Outcome.SUCCESS)
        Fixtures.createFile(projectRoot.resolve("sentinel.txt"), "keep")
        val clean = coordinator.run(operation("clean", projectRoot, tools))
        assertEquals(clean.message, Outcome.SUCCESS, clean.finalOutcome)
        assertTrue(Files.isRegularFile(projectRoot.resolve("sentinel.txt")))
        assertTrue(Files.isRegularFile(Path.of(planner.artifacts(projectRoot, Profile.RELEASE).elf)))
        assertTrue(Files.isDirectory(Path.of(planner.buildDirectory(projectRoot, Profile.DEBUG).toString())))
    }

    @Test
    fun `full clean removes only the selected managed directory and reconfigures`() {
        val projectRoot = generate("全清理")
        val coordinator = coordinatorFor(projectRoot)
        assertTrue(coordinator.runBuild(projectRoot, Profile.DEBUG, tools).finalOutcome == Outcome.SUCCESS)
        assertTrue(coordinator.runBuild(projectRoot, Profile.RELEASE, tools).finalOutcome == Outcome.SUCCESS)
        val configBefore = Files.readString(projectRoot.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH))
        val full = coordinator.run(operation("fullClean", projectRoot, tools), confirmDelete = { true })
        assertEquals(full.message, Outcome.SUCCESS, full.finalOutcome)
        assertTrue(Files.isDirectory(planner.buildDirectory(projectRoot, Profile.DEBUG)))
        assertTrue(Files.isRegularFile(Path.of(planner.artifacts(projectRoot, Profile.RELEASE).elf)))
        assertEquals(configBefore, Files.readString(projectRoot.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH)))
        assertTrue(Files.isRegularFile(projectRoot.resolve("src/main.c")))
    }

    @Test
    fun `generated project has no reference-checkout paths and vendor bytes are intact`() {
        val projectRoot = generate("可移植性")
        Files.walk(projectRoot).use { stream ->
            stream.filter { Files.isRegularFile(it) }
                .filter { Files.size(it) < 2_000_000 }
                .forEach { file ->
                    if (file.fileName.toString() == "CMakeUserPresets.json") return@forEach
                    val bytes = Files.readAllBytes(file)
                    if (bytes.any { it == 0.toByte() }) return@forEach
                    val text = String(bytes, Charsets.UTF_8)
                    assertFalse("${file} references the reference checkout", text.contains("/home/hhlong/code/gd32"))
                }
        }
        val verify = runner.run(
            io.github.gd32assistant.domain.CommandSpec(
                name = "verify_vendor",
                executable = tools.pythonExecutable,
                args = listOf(projectRoot.resolve("scripts/verify_vendor.py").toString()),
                workingDirectory = projectRoot.toString(),
            ),
        )
        assertEquals(verify.boundedTail, Outcome.SUCCESS, verify.outcome)
        assertTrue(verify.boundedTail.contains("PASS"))
    }
}
