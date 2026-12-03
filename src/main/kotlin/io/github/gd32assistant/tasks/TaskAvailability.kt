package io.github.gd32assistant.tasks

import io.github.gd32assistant.domain.ProjectDetector
import io.github.gd32assistant.state.Features
import io.github.gd32assistant.state.ProjectSnapshot
import io.github.gd32assistant.state.TaskRuntime

/** Availability is a pure function of the snapshot so tree, menu and shortcuts cannot disagree. */
sealed interface Availability {
    data object Available : Availability
    data class Disabled(val reason: String) : Availability
}

object TaskAvailability {

    fun evaluate(definition: TaskDefinition, snapshot: ProjectSnapshot): Availability {
        val runtime = snapshot.runtime
        if (runtime.busy) {
            if (definition.effects.any { it in MUTATING }) {
                val label = runtime.currentLabel ?: "其他任务"
                return Availability.Disabled("已有任务正在运行：$label。请等待完成或先停止。")
            }
            if (definition.effects.contains(TaskEffect.CONNECT_SERIAL) &&
                runtime.effects.any { it == TaskEffect.WRITE_FLASH || it == TaskEffect.DELETE_MANAGED_BUILD }
            ) {
                return Availability.Disabled("烧录/清理进行中，暂不能切换串口会话")
            }
        }

        if (definition.requiresProject) {
            when (val detection = snapshot.detection) {
                is ProjectDetector.Detection.Supported -> Unit
                is ProjectDetector.Detection.Unsupported ->
                    return Availability.Disabled("当前项目不是 GD32 工程：${detection.reason}")

                is ProjectDetector.Detection.Corrupt ->
                    return Availability.Disabled("工程配置损坏：${detection.reason}")
                else -> return Availability.Disabled("未知的工程状态")
            }
        }

        if (definition.effects.contains(TaskEffect.CONNECT_SERIAL) && !Features.serialMonitorAvailable) {
            return Availability.Disabled("串口监视尚未在这个构建中启用；请使用外部终端")
        }

        val tools = snapshot.tools
        when (definition.executorKey) {
            ExecutorKey.BUILD,
            ExecutorKey.CHECK,
            ExecutorKey.REBUILD,
            ExecutorKey.SIZE_BUILD,
            -> missingBuildTools(tools)?.let { return Availability.Disabled(it) }

            ExecutorKey.FLASH,
            ExecutorKey.FLASH_MONITOR,
            -> {
                missingBuildTools(tools)?.let { return Availability.Disabled(it) }
                if (!tools.hasOpenOcd) return Availability.Disabled("未配置 OpenOCD，无法烧录")
            }

            ExecutorKey.CONFIGURE,
            ExecutorKey.RECONFIGURE,
            ExecutorKey.FULL_CLEAN,
            -> missingConfigureTools(tools)?.let { return Availability.Disabled(it) }

            ExecutorKey.CLEAN -> if (!tools.hasCmake) {
                return Availability.Disabled("未配置 CMake，无法清理")
            }

            ExecutorKey.SIZE -> {
                if (!tools.hasArmGcc) return Availability.Disabled("未配置 Arm GNU Toolchain，无法分析 ELF")
                val artifact = snapshot.artifact
                if (artifact == null || !artifact.elfExists) {
                    return Availability.Disabled("当前构建类型没有 ELF；请先构建或使用“构建并分析大小”")
                }
            }

            ExecutorKey.OPEN_FIRMWARE -> {
                val artifact = snapshot.artifact
                if (artifact == null || !artifact.elfExists) {
                    return Availability.Disabled("当前构建类型尚未生成固件")
                }
            }

            ExecutorKey.OPEN_LOG -> {
                if (snapshot.lastLogPath == null) return Availability.Disabled("本次会话还没有任务日志")
            }

            ExecutorKey.ADOPT_PROJECT -> {
                if (snapshot.detection !is ProjectDetector.Detection.Unsupported) {
                    return Availability.Disabled("当前项目已经有 GD32 元数据")
                }
            }

            ExecutorKey.STOP_MONITOR -> if (!snapshot.serialOpen) {
                return Availability.Disabled("当前没有打开的串口监视")
            }

            ExecutorKey.OPEN_MONITOR -> Unit
            else -> Unit
        }

        if (definition.executorKey == ExecutorKey.CHECK && tools.resolvedCtest().isEmpty()) {
            return Availability.Disabled("未找到 CTest，无法执行无板检查")
        }

        return Availability.Available
    }

    private fun missingBuildTools(tools: io.github.gd32assistant.tools.ToolchainSnapshot): String? {
        val missing = buildList {
            if (!tools.hasCmake) add("CMake")
            if (!tools.hasNinja) add("Ninja")
            if (!tools.hasPython) add("Python 3")
            if (!tools.hasArmGcc) add("Arm GNU Toolchain")
        }
        return if (missing.isEmpty()) null else "缺少工具：${missing.joinToString("、")}。请打开全局工具设置。"
    }

    private fun missingConfigureTools(tools: io.github.gd32assistant.tools.ToolchainSnapshot): String? {
        val missing = buildList {
            if (!tools.hasCmake) add("CMake")
            if (!tools.hasNinja) add("Ninja")
            if (!tools.hasPython) add("Python 3")
            if (!tools.hasArmGcc) add("Arm GNU Toolchain")
        }
        return if (missing.isEmpty()) null else "缺少工具：${missing.joinToString("、")}。请打开全局工具设置。"
    }

    private val MUTATING = setOf(TaskEffect.MUTATE_BUILD, TaskEffect.DELETE_MANAGED_BUILD, TaskEffect.WRITE_FLASH)
}
