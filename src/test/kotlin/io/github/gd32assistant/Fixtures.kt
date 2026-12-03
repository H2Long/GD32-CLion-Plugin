package io.github.gd32assistant

import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.ProbeId
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.nio.file.Files
import java.nio.file.Path

object Fixtures {

    fun device() = DeviceRepository.fromResources().require("gd32f303cct6")

    fun config(clock: ClockId = ClockId.IRC8M, probe: ProbeId = ProbeId.STLINK) = ProjectConfig(
        templateId = "gd32f303cc-v1",
        deviceId = "gd32f303cct6",
        clockId = clock,
        probeId = probe,
    )

    fun tools(root: Path = Path.of("/opt/toolchain"), ninja: String = "/usr/bin/ninja") = ToolchainSnapshot(
        cmakeExecutable = "/usr/bin/cmake",
        ctestExecutable = "/usr/bin/ctest",
        ninjaExecutable = ninja,
        pythonExecutable = "/usr/bin/python3",
        armGccRoot = root.toString(),
        armGdbExecutable = "$root/bin/arm-none-eabi-gdb",
        openocdExecutable = "/usr/bin/openocd",
        openocdScripts = "/usr/share/openocd/scripts",
    )

    fun tempDir(prefix: String = "gd32-test-"): Path = Files.createTempDirectory(prefix).toAbsolutePath()

    fun createFile(path: Path, content: String = ""): Path {
        Files.createDirectories(path.parent)
        Files.writeString(path, content)
        return path
    }

    fun fakeElf(projectRoot: Path, profileId: String = "debug", content: String = "ELF"): Path {
        val dir = projectRoot.resolve("build/gd32-assistant/$profileId")
        createFile(dir.resolve("gd32f303cc.elf"), content)
        createFile(dir.resolve("gd32f303cc.hex"), ":00000001FF")
        createFile(dir.resolve("gd32f303cc.bin"), "BIN")
        createFile(dir.resolve("gd32f303cc.map"), "MAP")
        return dir.resolve("gd32f303cc.elf")
    }
}
