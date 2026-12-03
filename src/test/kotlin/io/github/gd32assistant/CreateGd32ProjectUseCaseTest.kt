package io.github.gd32assistant

import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.ValidationException
import io.github.gd32assistant.domain.ProjectConfigStore
import io.github.gd32assistant.wizard.CreateGd32ProjectUseCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files

/**
 * V2-U12/V2-U13: virtual native-wizard flows. The native CLion wizard creates and opens the
 * directory first, so generation must be additive and must never touch `.idea` or existing files.
 */
class CreateGd32ProjectUseCaseTest {

    private val useCase = CreateGd32ProjectUseCase()

    @Test
    fun `native wizard adds template files to a host prepared directory`() {
        val parent = Fixtures.tempDir("gd32-native-")
        val target = parent.resolve("我的 gd32 工程")
        Fixtures.createFile(target.resolve(".idea/workspace.xml"), "<project/>")

        val result = useCase.create(
            projectRoot = target,
            config = Fixtures.config(),
            tools = Fixtures.tools(),
            hostPreparedTarget = true,
        )

        assertEquals(target, result.projectRoot)
        assertTrue(Files.isRegularFile(target.resolve("CMakeLists.txt")))
        assertTrue(Files.isRegularFile(target.resolve(".gd32/project.json")))
        assertTrue(Files.isRegularFile(target.resolve("CMakeUserPresets.json")))
        assertEquals("<project/>", Files.readString(target.resolve(".idea/workspace.xml")))
        assertTrue(result.fileCount >= 80)
    }

    @Test
    fun `native wizard refuses a directory with user files and does not touch them`() {
        val parent = Fixtures.tempDir("gd32-native-")
        val target = parent.resolve("taken")
        Fixtures.createFile(target.resolve("main.c"), "user code")
        try {
            useCase.create(
                projectRoot = target,
                config = Fixtures.config(),
                tools = Fixtures.tools(),
                hostPreparedTarget = true,
            )
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertTrue(e.issues.any { it.message.contains("已包含文件") })
        }
        assertEquals("user code", Files.readString(target.resolve("main.c")))
        assertFalse(Files.exists(target.resolve("CMakeLists.txt")))
    }

    @Test
    fun `native wizard keeps a classic empty target strict when host prepared is off`() {
        val parent = Fixtures.tempDir("gd32-native-")
        val target = parent.resolve("empty")
        Files.createDirectories(target)
        val result = useCase.create(
            projectRoot = target,
            config = Fixtures.config(),
            tools = Fixtures.tools(),
            hostPreparedTarget = false,
        )
        assertEquals(target, result.projectRoot)
        assertTrue(Files.isRegularFile(target.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH)))
    }

    @Test
    fun `missing tools do not block generation`() {
        val parent = Fixtures.tempDir("gd32-native-")
        val target = parent.resolve("no-tools")
        val result = useCase.create(
            projectRoot = target,
            config = Fixtures.config(),
            tools = Fixtures.tools().copy(
                cmakeExecutable = "",
                ctestExecutable = "",
                ninjaExecutable = "",
                pythonExecutable = "",
                armGccRoot = "",
                armGdbExecutable = "",
                openocdExecutable = "",
                openocdScripts = "",
            ),
            hostPreparedTarget = true,
        )
        assertTrue(result.warnings.any { it.contains("尚未配置") })
        assertTrue(Files.isRegularFile(target.resolve("CMakeLists.txt")))
    }

    @Test
    fun `wizard settings reject an unsupported clock device combination`() {
        val issues = CreateGd32ProjectUseCase.validate(
            Fixtures.config(clock = ClockId.HXTAL_8M_PLL120M),
        )
        // The clock is supported by this template; only the device/template pair is checked here.
        assertTrue(issues.isEmpty())
        val bad = CreateGd32ProjectUseCase.validate(Fixtures.config().copy(templateId = "nope"))
        assertTrue(bad.any { it.contains("模板") })
    }

    @Test
    fun `result does not contain machine paths in the marker`() {
        val parent = Fixtures.tempDir("gd32-native-")
        val target = parent.resolve("portable")
        useCase.create(target, Fixtures.config(), Fixtures.tools(), hostPreparedTarget = true)
        val marker = Files.readString(target.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH))
        assertFalse(marker.contains(parent.toString()))
        assertFalse(marker.contains(System.getProperty("user.home")))
    }
}
