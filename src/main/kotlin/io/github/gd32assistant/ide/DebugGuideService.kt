package io.github.gd32assistant.ide

import io.github.gd32assistant.domain.DeviceDefinition
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.execution.CommandPlanner
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.nio.file.Path

/**
 * Builds the CLion debug-configuration guide from the *current* project, profile, probe and tool
 * settings. It only prints instructions: it never starts an OpenOCD server, never writes Flash and
 * never touches `.idea` files.
 */
class DebugGuideService(private val planner: CommandPlanner = CommandPlanner()) {

    data class Guide(
        val profile: Profile,
        val elf: String,
        val gdb: String,
        val openocd: String,
        val boardConfig: String,
        val arguments: String,
        val lines: List<String>,
        val notes: List<String>,
    )

    fun build(
        projectRoot: Path,
        config: ProjectConfig,
        device: DeviceDefinition,
        tools: ToolchainSnapshot,
        profile: Profile,
    ): Guide {
        val elf = planner.artifacts(projectRoot, profile).elf
        val boardConfig = projectRoot.resolve("openocd/${config.probeId.configFile}").toString()
        // A configured-but-missing executable must be reported as unavailable, not printed as if usable.
        val configuredGdb = tools.resolvedGdb()
        val gdb = configuredGdb.takeIf { it.isNotEmpty() && java.io.File(it).isFile } ?: ""
        val openocd = tools.openocdExecutable.takeIf { it.isNotEmpty() && java.io.File(it).isFile } ?: ""
        val scriptArgs = buildList {
            if (tools.openocdScripts.isNotEmpty()) add("-s ${tools.openocdScripts}")
            add("-s $projectRoot/openocd")
            add("-f $boardConfig")
        }.joinToString(" ")

        val lines = buildList {
            add("CLion Run Configuration: OpenOCD Download & Run（或 Embedded GDB Server）")
            add("Target: firmware")
            add("ELF: $elf")
            add("GDB: ${gdb.ifEmpty { "<未配置 Arm GDB>" }}")
            add("OpenOCD: ${openocd.ifEmpty { "<未配置 OpenOCD>" }}")
            add("Board cfg: $boardConfig")
            add("OpenOCD 参数: $scriptArgs")
            add("GDB port: 3333")
            add("芯片: ${device.displayName}（${device.core}, ${device.flashBytes / 1024} KiB Flash, ${device.ramBytes / 1024} KiB SRAM）")
            add("探针: ${config.probeId.displayName}")
            add("构建类型: ${profile.displayName}")
            add("")
            add("在 CLion 中的步骤：")
            add("1. Settings → Build, Execution, Deployment → Debugger → GDB 服务器/Embedded GDB Server 选择目标 ELF：$elf")
            add("2. Run → Edit Configurations… → + → OpenOCD Download & Run")
            add("3. 在配置中选择上面列出的 ELF、OpenOCD 可执行文件和 board cfg 路径")
            add("4. 若 CLion 要求，GDB 服务器端口填 3333，并确认探针已连接")
            add("5. Debug 启动；首次下载会写入 Flash，请确认目标型号与接线")
        }

        val notes = buildList {
            if (gdb.isEmpty()) {
                add("未配置可用的 Arm GDB（${configuredGdb.ifEmpty { "未设置" }}），CLion 图形调试不可用；构建与无板检查不受影响。")
            }
            if (openocd.isEmpty()) {
                add("未配置可用的 OpenOCD（${tools.openocdExecutable.ifEmpty { "未设置" }}），无法建立调试会话。")
            }
            add("不要让外部 OpenOCD 与本插件/CLion 管理的 OpenOCD 同时占用同一探针或 3333 端口。")
            add("ARM ELF 不能在宿主 Linux 上直接运行；调试需由 CLion 通过 GDB server 下载到目标板。")
            if (config.clockId.requiresExternalCrystal) add("当前选择 HXTAL 8 MHz 时钟，请确认板上晶振。")
        }

        return Guide(profile, elf, gdb, openocd, boardConfig, scriptArgs, lines, notes)
    }
}
