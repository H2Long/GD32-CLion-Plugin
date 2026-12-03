package io.github.gd32assistant.execution

import io.github.gd32assistant.domain.CommandSpec
import io.github.gd32assistant.domain.FirmwareArtifacts
import io.github.gd32assistant.domain.HardwareEffect
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.ValidationException
import io.github.gd32assistant.domain.ValidationIssue
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.nio.file.Path

/** One step of a pipeline; a null spec means the step is intentionally skipped. */
data class PlannedStep(
    val name: String,
    val spec: CommandSpec?,
    val required: Boolean,
    val skipReason: String? = null,
)

/**
 * Produces deterministic command plans. It never executes anything, which lets tests assert the
 * exact argv, working directories, profiles and hardware effects without touching hardware.
 */
class CommandPlanner {

    fun buildDirectory(projectRoot: Path, profile: Profile): Path =
        projectRoot.resolve("build/gd32-assistant/${profile.id}")

    fun presetName(profile: Profile): String = "gd32-assistant-${profile.id}"

    fun artifacts(projectRoot: Path, profile: Profile): FirmwareArtifacts {
        val dir = buildDirectory(projectRoot, profile)
        return FirmwareArtifacts(
            elf = dir.resolve("gd32f303cc.elf").toString(),
            hex = dir.resolve("gd32f303cc.hex").toString(),
            bin = dir.resolve("gd32f303cc.bin").toString(),
            map = dir.resolve("gd32f303cc.map").toString(),
        )
    }

    fun planBuild(projectRoot: Path, profile: Profile, tools: ToolchainSnapshot): List<PlannedStep> {
        requireBuildTools(tools)
        return listOf(
            PlannedStep("配置 CMake（${profile.displayName}）", configureSpec(projectRoot, profile, tools), required = true),
            PlannedStep("构建固件（${profile.displayName}）", buildSpec(projectRoot, profile, tools), required = true),
        )
    }

    /** Configure only: generates the build system and does not require a newly produced ELF. */
    fun planConfigure(projectRoot: Path, profile: Profile, tools: ToolchainSnapshot): List<PlannedStep> {
        requireBuildTools(tools)
        return listOf(
            PlannedStep("配置 CMake（${profile.displayName}）", configureSpec(projectRoot, profile, tools), required = true),
        )
    }

    /**
     * Clean only. When the managed build directory has no CMakeCache the task is a normal
     * SKIPPED result ("无需清理"), not a tool error and not a reason to build first.
     */
    fun planClean(projectRoot: Path, profile: Profile, tools: ToolchainSnapshot): List<PlannedStep> {
        requireCmake(tools)
        val buildDir = buildDirectory(projectRoot, profile)
        if (!java.nio.file.Files.isRegularFile(buildDir.resolve("CMakeCache.txt"))) {
            return listOf(
                PlannedStep(
                    "清理构建产物（${profile.displayName}）",
                    null,
                    required = false,
                    skipReason = "构建目录没有 CMakeCache，无需清理",
                ),
            )
        }
        return listOf(
            PlannedStep(
                "清理构建产物（${profile.displayName}）",
                CommandSpec(
                    name = "Clean ${presetName(profile)}",
                    executable = tools.cmakeExecutable,
                    args = listOf("--build", buildDir.toString(), "--target", "clean"),
                    workingDirectory = projectRoot.toString(),
                    timeoutMillis = 10 * 60 * 1000,
                ),
                required = true,
            ),
        )
    }

    /** Rebuild in one session: configure, clean when possible, then build. */
    fun planRebuild(projectRoot: Path, profile: Profile, tools: ToolchainSnapshot): List<PlannedStep> {
        val steps = mutableListOf<PlannedStep>()
        steps += planConfigure(projectRoot, profile, tools)
        steps += planClean(projectRoot, profile, tools).filterNot { it.spec == null }
        steps += PlannedStep("构建固件（${profile.displayName}）", buildSpec(projectRoot, profile, tools), required = true)
        return steps
    }

    /** Board-less check: configure, build, CTest, then an OpenOCD configuration parse. */
    fun planCheck(projectRoot: Path, profile: Profile, tools: ToolchainSnapshot): List<PlannedStep> {
        requireBuildTools(tools)
        if (tools.resolvedCtest().isEmpty()) {
            throw ValidationException(
                listOf(
                    ValidationIssue(
                        "CTest",
                        "找不到与 CMake 同目录的 ctest，请在 Settings → Tools → GD32 Assistant 中指定 CTest 路径",
                    ),
                ),
            )
        }
        val steps = planBuild(projectRoot, profile, tools).toMutableList()
        steps += PlannedStep(
            "固件布局与源码完整性检查",
            CommandSpec(
                name = "CTest ${presetName(profile)}",
                executable = tools.resolvedCtest(),
                args = listOf("--preset", presetName(profile), "--output-on-failure"),
                workingDirectory = projectRoot.toString(),
                timeoutMillis = 10 * 60 * 1000,
            ),
            required = true,
        )
        steps += if (tools.hasOpenOcd) {
            PlannedStep(
                "OpenOCD 配置解析（noinit，不连接硬件）",
                CommandSpec(
                    name = "OpenOCD noinit",
                    executable = tools.cmakeExecutable,
                    args = listOf("--build", buildDirectory(projectRoot, profile).toString(), "--target", "openocd-check"),
                    workingDirectory = projectRoot.toString(),
                    timeoutMillis = 5 * 60 * 1000,
                    hardwareEffect = HardwareEffect.NONE,
                ),
                required = false,
            )
        } else {
            PlannedStep(
                "OpenOCD 配置解析（noinit）",
                null,
                required = false,
                skipReason = "未配置 OpenOCD，已跳过 OpenOCD 检查；固件检查结果不受影响",
            )
        }
        return steps
    }

    /** Flash always reconfigures and rebuilds first; the caller must confirm before this plan runs. */
    fun planFlash(projectRoot: Path, profile: Profile, tools: ToolchainSnapshot): List<PlannedStep> {
        requireBuildTools(tools)
        if (!tools.hasOpenOcd) {
            throw ValidationException(
                listOf(ValidationIssue("OpenOCD", "未配置 OpenOCD，无法烧录。请先在设置中选择 OpenOCD 可执行文件")),
            )
        }
        val steps = planBuild(projectRoot, profile, tools).toMutableList()
        steps += PlannedStep(
            "烧录并校验（${profile.displayName}）",
            CommandSpec(
                name = "Flash ${presetName(profile)}",
                executable = tools.cmakeExecutable,
                args = listOf("--build", buildDirectory(projectRoot, profile).toString(), "--target", "flash"),
                workingDirectory = projectRoot.toString(),
                timeoutMillis = 10 * 60 * 1000,
                hardwareEffect = HardwareEffect.WRITE_FLASH,
            ),
            required = true,
        )
        return steps
    }

    private fun configureSpec(projectRoot: Path, profile: Profile, tools: ToolchainSnapshot) = CommandSpec(
        name = "Configure ${presetName(profile)}",
        executable = tools.cmakeExecutable,
        args = listOf("--preset", presetName(profile)),
        workingDirectory = projectRoot.toString(),
        timeoutMillis = 10 * 60 * 1000,
    )

    private fun buildSpec(projectRoot: Path, profile: Profile, tools: ToolchainSnapshot) = CommandSpec(
        name = "Build ${presetName(profile)}",
        executable = tools.cmakeExecutable,
        args = listOf("--build", "--preset", presetName(profile)),
        workingDirectory = projectRoot.toString(),
        timeoutMillis = 30 * 60 * 1000,
    )

    private fun requireCmake(tools: ToolchainSnapshot) {
        if (!tools.hasCmake) {
            throw ValidationException(listOf(ValidationIssue("CMake", "未配置 CMake 可执行文件")))
        }
    }

    private fun requireBuildTools(tools: ToolchainSnapshot) {
        val issues = mutableListOf<ValidationIssue>()
        if (!tools.hasCmake) issues += ValidationIssue("CMake", "未配置 CMake 可执行文件")
        if (!tools.hasNinja) issues += ValidationIssue("Ninja", "未配置 Ninja 可执行文件")
        if (!tools.hasArmGcc) issues += ValidationIssue("Arm GNU Toolchain", "未配置 Arm GNU Toolchain 根目录")
        if (!tools.hasPython) issues += ValidationIssue("Python 3", "未配置 Python 3 可执行文件")
        if (issues.isNotEmpty()) throw ValidationException(issues)
    }
}
