package io.github.gd32assistant

import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.ide.DebugGuideService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

class DebugGuideServiceTest {

    private val service = DebugGuideService()
    private val project = Path.of("/work/my project/中文工程")

    @Test
    fun `guide follows the current profile`() {
        val debug = service.build(project, Fixtures.config(), Fixtures.device(), Fixtures.tools(), Profile.DEBUG)
        assertTrue(debug.elf.endsWith("build/gd32-assistant/debug/gd32f303cc.elf"))
        val release = service.build(project, Fixtures.config(), Fixtures.device(), Fixtures.tools(), Profile.RELEASE)
        assertTrue(release.elf.endsWith("build/gd32-assistant/release/gd32f303cc.elf"))
        assertFalse(release.elf.contains("/debug/"))
    }

    @Test
    fun `guide uses the probe configuration from project settings`() {
        val stlink = service.build(
            project, Fixtures.config(), Fixtures.device(), Fixtures.tools(), Profile.DEBUG,
        )
        assertTrue(stlink.boardConfig.endsWith("openocd/stlink.cfg"))
        assertTrue(stlink.lines.any { it.contains("GDB port: 3333") })

        val dap = service.build(
            project,
            Fixtures.config(probe = io.github.gd32assistant.domain.ProbeId.CMSIS_DAP),
            Fixtures.device(),
            Fixtures.tools(),
            Profile.DEBUG,
        )
        assertTrue(dap.boardConfig.endsWith("openocd/cmsis-dap.cfg"))
        assertTrue(dap.arguments.contains("-f ${project}/openocd/cmsis-dap.cfg"))
        assertTrue(dap.arguments.contains("-s /usr/share/openocd/scripts"))
        assertTrue(dap.arguments.contains("-s $project/openocd"))
    }

    @Test
    fun `missing gdb and openocd are stated explicitly`() {
        val tools = Fixtures.tools().copy(armGdbExecutable = "", openocdExecutable = "", openocdScripts = "")
        val guide = service.build(project, Fixtures.config(), Fixtures.device(), tools, Profile.DEBUG)
        assertTrue(guide.notes.any { it.contains("未配置可用的 Arm GDB") })
        assertTrue(guide.notes.any { it.contains("未配置可用的 OpenOCD") })
        assertTrue(guide.lines.any { it.contains("<未配置 Arm GDB>") })
    }

    @Test
    fun `guide never claims to start a server or write flash`() {
        val guide = service.build(project, Fixtures.config(), Fixtures.device(), Fixtures.tools(), Profile.DEBUG)
        val text = guide.lines.joinToString("\n")
        assertTrue(text.contains("OpenOCD Download & Run"))
        assertTrue(guide.notes.any { it.contains("不要让外部 OpenOCD") })
        assertTrue(guide.notes.any { it.contains("不能在宿主 Linux 上直接运行") })
        assertEquals(Profile.DEBUG, guide.profile)
    }
}
