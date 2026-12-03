package io.github.gd32assistant.tools

import io.github.gd32assistant.domain.CommandSpec
import io.github.gd32assistant.execution.ProcessRunner
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

enum class CheckStatus { PASS, WARNING, MISSING, INCOMPATIBLE, SKIPPED }

data class ToolCheck(
    val id: String,
    val label: String,
    val path: String,
    val version: String,
    val status: CheckStatus,
    val detail: String,
    val advice: String = "",
)

/**
 * Environment report. `canBuild`, `canFlash` and `canDebug` are separate on purpose: a missing
 * debugger or OpenOCD must never block a plain firmware build.
 */
data class EnvironmentReport(
    val checks: List<ToolCheck>,
    val checkedAtMillis: Long = System.currentTimeMillis(),
) {
    val canBuild: Boolean
        get() = statusOf("cmake") == CheckStatus.PASS &&
            statusOf("ninja") == CheckStatus.PASS &&
            statusOf("python") == CheckStatus.PASS &&
            statusOf("arm-gcc") == CheckStatus.PASS

    val canFlash: Boolean
        get() = canBuild && statusOf("openocd") == CheckStatus.PASS && statusOf("openocd-scripts") == CheckStatus.PASS

    val canDebug: Boolean
        get() = canFlash && statusOf("arm-gdb") == CheckStatus.PASS

    fun statusOf(id: String): CheckStatus =
        checks.firstOrNull { it.id == id }?.status ?: CheckStatus.SKIPPED

    fun failedChecks(): List<ToolCheck> = checks.filter { it.status == CheckStatus.MISSING || it.status == CheckStatus.INCOMPATIBLE }

    val summary: String
        get() = buildList {
            if (canBuild) add("构建可用") else add("构建不可用")
            if (canFlash) add("烧录可用") else add("烧录不可用")
            if (canDebug) add("调试可用") else add("调试不可用")
        }.joinToString("，")
}

/**
 * Runs short, read-only version/capability probes for each configured tool. Checks never modify the
 * machine, never install anything and never touch a debug probe.
 */
class ToolDetector(
    private val runner: ProcessRunner,
    private val probeTimeoutMillis: Long = DEFAULT_PROBE_TIMEOUT_MILLIS,
) {

    fun detect(tools: ToolchainSnapshot, isCancelled: () -> Boolean = { false }): EnvironmentReport {
        val checks = mutableListOf<ToolCheck>()

        checks += probe("cmake", "CMake", tools.cmakeExecutable, listOf("--version")) { output ->
            val version = Regex("cmake version ([0-9]+\\.[0-9]+(?:\\.[0-9]+)?)").find(output)?.groupValues?.get(1)
            when {
                version == null -> ProbeVerdict(CheckStatus.INCOMPATIBLE, "", "无法从输出中解析 CMake 版本", "请确认这是 CMake 官方可执行文件")
                compareVersions(version, "3.25") < 0 -> ProbeVerdict(
                    CheckStatus.INCOMPATIBLE, version,
                    "CMake $version 低于 3.25，无法读取 presets schema 版本 6",
                    "请安装 CMake ≥ 3.25，或在设置中指定新版本 CMake",
                )
                else -> ProbeVerdict(CheckStatus.PASS, version, "CMake $version 可用", "")
            }
        }

        checks += probe("ctest", "CTest", tools.resolvedCtest(), listOf("--version")) { output ->
            val version = Regex("ctest version ([0-9]+\\.[0-9]+(?:\\.[0-9]+)?)").find(output)?.groupValues?.get(1)
            if (version == null) {
                ProbeVerdict(CheckStatus.INCOMPATIBLE, "", "无法解析 CTest 版本", "请使用与 CMake 同一安装的 ctest")
            } else {
                ProbeVerdict(CheckStatus.PASS, version, "CTest $version 可用", "")
            }
        }

        checks += probe("ninja", "Ninja", tools.ninjaExecutable, listOf("--version")) { output ->
            val version = output.trim().lineSequence().firstOrNull { it.isNotBlank() } ?: ""
            if (version.isEmpty()) {
                ProbeVerdict(CheckStatus.INCOMPATIBLE, "", "Ninja 没有输出版本", "请确认这是 Ninja 构建工具")
            } else {
                ProbeVerdict(CheckStatus.PASS, version, "Ninja $version 可用", "")
            }
        }

        checks += probe("python", "Python 3", tools.pythonExecutable, listOf("--version")) { output ->
            val version = Regex("Python ([0-9]+\\.[0-9]+(?:\\.[0-9]+)?)").find(output)?.groupValues?.get(1)
            when {
                version == null -> ProbeVerdict(CheckStatus.INCOMPATIBLE, "", "无法解析 Python 版本", "请选择 Python 3.9 或更新版本")
                compareVersions(version, "3.9") < 0 -> ProbeVerdict(
                    CheckStatus.INCOMPATIBLE, version, "Python $version 太低（脚本需要 ≥ 3.9）", "请安装 Python 3.9+",
                )
                else -> ProbeVerdict(CheckStatus.PASS, version, "Python $version 可用", "")
            }
        }

        checks += armGccCheck(tools, isCancelled)
        checks += armGdbCheck(tools, isCancelled)
        checks += openOcdCheck(tools)
        checks += openOcdScriptsCheck(tools)

        return EnvironmentReport(checks)
    }

    private fun armGccCheck(tools: ToolchainSnapshot, isCancelled: () -> Boolean): ToolCheck {
        val compiler = tools.armGccCompiler
        if (compiler.isEmpty()) return missing("arm-gcc", "Arm GNU Toolchain", "未配置 Arm GNU Toolchain 根目录", "在设置中选择 GNU Tools for Arm Embedded Processors 的根目录")
        if (!File(compiler).isFile) return missing("arm-gcc", "Arm GNU Toolchain", "找不到编译器：$compiler", "根目录下应存在 bin/arm-none-eabi-gcc")

        val triple = run(compiler, listOf("-dumpmachine"))
        if (triple.exitCode != 0) {
            return ToolCheck("arm-gcc", "Arm GNU Toolchain", compiler, "", CheckStatus.INCOMPATIBLE,
                "arm-none-eabi-gcc -dumpmachine 失败", "请确认工具链完整安装（不是宿主 gcc 改名）")
        }
        val target = triple.output.trim().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        if (target != "arm-none-eabi") {
            return ToolCheck("arm-gcc", "Arm GNU Toolchain", compiler, "", CheckStatus.INCOMPATIBLE,
                "目标三元组为 '$target'，不是 arm-none-eabi", "选择面向 Cortex-M/arm-none-eabi 的 Arm GNU Toolchain")
        }

        val versionOutput = run(compiler, listOf("--version")).output
        val version = Regex("([0-9]+\\.[0-9]+\\.[0-9]+)").find(versionOutput)?.value ?: ""

        val missingRuntime = mutableListOf<String>()
        val libc = run(compiler, listOf("-print-file-name=libc.a")).output.trim()
        if (!libc.endsWith("libc.a") || !File(libc).isFile) missingRuntime += "libc.a"
        for (spec in listOf("nano.specs", "nosys.specs")) {
            val path = run(compiler, listOf("-print-file-name=$spec")).output.trim()
            if (path == spec || path.isEmpty() || !File(path).isFile) missingRuntime += spec
        }
        if (missingRuntime.isNotEmpty()) {
            return ToolCheck("arm-gcc", "Arm GNU Toolchain", compiler, version, CheckStatus.INCOMPATIBLE,
                "缺少 newlib/spec 文件：${missingRuntime.joinToString(", ")}",
                "安装完整的 newlib 与 nosys/nano specs（通常随官方 Arm GNU Toolchain）")
        }
        if (isCancelled()) return ToolCheck("arm-gcc", "Arm GNU Toolchain", compiler, version, CheckStatus.SKIPPED, "检查已取消")
        return ToolCheck("arm-gcc", "Arm GNU Toolchain", compiler, version, CheckStatus.PASS,
            "arm-none-eabi GCC $version，newlib/nano/nosys 完整", "")
    }

    private fun armGdbCheck(tools: ToolchainSnapshot, @Suppress("UNUSED_PARAMETER") isCancelled: () -> Boolean): ToolCheck {
        val gdb = tools.resolvedGdb()
        if (gdb.isEmpty()) {
            return ToolCheck("arm-gdb", "Arm GDB", "", "", CheckStatus.MISSING,
                "未配置 Arm GDB；构建与无板检查仍可用，图形调试不可用",
                "图形调试需要与 GCC 同一工具链的 arm-none-eabi-gdb")
        }
        if (!File(gdb).isFile) {
            return ToolCheck("arm-gdb", "Arm GDB", gdb, "", CheckStatus.MISSING,
                "找不到 $gdb；图形调试不可用，构建与无板检查仍可用", "在设置中指定 arm-none-eabi-gdb 的绝对路径")
        }
        val output = run(gdb, listOf("--version")).output
        val version = Regex("([0-9]+\\.[0-9]+(?:\\.[0-9]+)?)").find(output)?.value ?: ""
        val sameToolchain = tools.armGccRoot.isNotEmpty() && File(gdb).toPath().startsWith(File(tools.armGccRoot).toPath())
        val warning = if (!sameToolchain) "GDB 不在已配置的 GCC 根目录下，请确认来自同一工具链" else ""
        return if (warning.isEmpty()) {
            ToolCheck("arm-gdb", "Arm GDB", gdb, version, CheckStatus.PASS, "GDB $version 可用", "")
        } else {
            ToolCheck("arm-gdb", "Arm GDB", gdb, version, CheckStatus.WARNING, warning, "建议使用 $tools.armGccRoot/bin/arm-none-eabi-gdb")
        }
    }

    private fun openOcdCheck(tools: ToolchainSnapshot): ToolCheck {
        if (!tools.hasOpenOcd) {
            return ToolCheck("openocd", "OpenOCD", "", "", CheckStatus.MISSING,
                "未配置 OpenOCD；固件构建与固件检查仍可用", "安装 OpenOCD 0.12+ 并在设置中选择可执行文件")
        }
        if (!File(tools.openocdExecutable).isFile) {
            return missing("openocd", "OpenOCD", "找不到 ${tools.openocdExecutable}", "在设置中选择标准 OpenOCD 的绝对路径")
        }
        val output = run(tools.openocdExecutable, listOf("--version")).output
        val version = Regex("((?:v)?[0-9]+\\.[0-9]+\\.[0-9]+[^\\s]*)").find(output)?.value ?: ""
        val esp32 = output.contains("esp32", ignoreCase = true)
        return if (esp32) {
            ToolCheck("openocd", "OpenOCD", tools.openocdExecutable, version, CheckStatus.WARNING,
                "该 OpenOCD 看起来是 ESP32 专用分支，可能不含 GD32/STM32 target 脚本",
                "选择系统发行版的 OpenOCD（例如 /usr/bin/openocd 0.12+）")
        } else {
            ToolCheck("openocd", "OpenOCD", tools.openocdExecutable, version, CheckStatus.PASS, "OpenOCD $version 可用", "")
        }
    }

    private fun openOcdScriptsCheck(tools: ToolchainSnapshot): ToolCheck {
        if (!tools.hasOpenOcd) {
            return ToolCheck("openocd-scripts", "OpenOCD 脚本目录", "", "", CheckStatus.SKIPPED, "未配置 OpenOCD", "")
        }
        if (tools.openocdScripts.isEmpty()) {
            return ToolCheck("openocd-scripts", "OpenOCD 脚本目录", "", "", CheckStatus.MISSING,
                "未配置 OpenOCD scripts 目录", "通常为 /usr/share/openocd/scripts")
        }
        val dir = Path.of(tools.openocdScripts)
        if (!Files.isDirectory(dir)) {
            return ToolCheck("openocd-scripts", "OpenOCD 脚本目录", dir.toString(), "", CheckStatus.MISSING,
                "目录不存在：$dir", "选择 OpenOCD 的 scripts 目录")
        }
        val required = listOf("target/stm32f1x.cfg", "interface/stlink.cfg", "interface/cmsis-dap.cfg")
        val missing = required.filterNot { Files.isRegularFile(dir.resolve(it)) }
        return if (missing.isEmpty()) {
            ToolCheck("openocd-scripts", "OpenOCD 脚本目录", dir.toString(), "", CheckStatus.PASS,
                "找到 target/stm32f1x.cfg 与探针脚本", "")
        } else {
            ToolCheck("openocd-scripts", "OpenOCD 脚本目录", dir.toString(), "", CheckStatus.INCOMPATIBLE,
                "缺少脚本：${missing.joinToString(", ")}", "选择完整 OpenOCD scripts 目录")
        }
    }

    private fun missing(id: String, label: String, detail: String, advice: String) =
        ToolCheck(id, label, "", "", CheckStatus.MISSING, detail, advice)

    private data class ProbeVerdict(val status: CheckStatus, val version: String, val detail: String, val advice: String)

    private class ProbeOutput(val exitCode: Int, val output: String)

    private fun run(executable: String, args: List<String>): ProbeOutput {
        val spec = CommandSpec(
            name = "probe",
            executable = executable,
            args = args,
            workingDirectory = System.getProperty("java.io.tmpdir") ?: "/tmp",
            timeoutMillis = probeTimeoutMillis,
        )
        val result = runner.run(spec)
        return ProbeOutput(result.exitCode ?: -1, result.boundedTail)
    }

    private fun probe(
        id: String,
        label: String,
        executable: String,
        args: List<String>,
        interpret: (String) -> ProbeVerdict,
    ): ToolCheck {
        if (executable.isEmpty()) return missing(id, label, "未配置 $label 路径", "在设置中选择 $label 可执行文件")
        if (!File(executable).isFile) return missing(id, label, "找不到可执行文件：$executable", "在设置中重新选择 $label")
        val output = run(executable, args)
        if (output.exitCode != 0) {
            return ToolCheck(id, label, executable, "", CheckStatus.INCOMPATIBLE,
                "$executable ${args.joinToString(" ")} 退出码 ${output.exitCode}", "请确认该路径是有效的 $label")
        }
        val verdict = interpret(output.output)
        return ToolCheck(id, label, executable, verdict.version, verdict.status, verdict.detail, verdict.advice)
    }

    companion object {
        const val DEFAULT_PROBE_TIMEOUT_MILLIS = 10_000L

        fun compareVersions(a: String, b: String): Int {
            val pa = a.split('.').map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }
            val pb = b.split('.').map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(pa.size, pb.size)) {
                val x = pa.getOrElse(i) { 0 }
                val y = pb.getOrElse(i) { 0 }
                if (x != y) return x.compareTo(y)
            }
            return 0
        }
    }
}
