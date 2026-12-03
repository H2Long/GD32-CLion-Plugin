package io.github.gd32assistant.domain

import java.nio.file.Files
import java.nio.file.Path

/**
 * Decides whether a directory is a project this plugin can operate on. A plain CMakeLists.txt is
 * never enough: the plugin marker plus the declared template files must all be present.
 */
class ProjectDetector(
    private val deviceRepository: DeviceRepository,
    private val configStore: ProjectConfigStore = ProjectConfigStore(),
) {

    sealed interface Detection {
        data class Supported(
            val projectRoot: Path,
            val config: ProjectConfig,
            val device: DeviceDefinition,
        ) : Detection

        /** A directory without the plugin marker. */
        data class Unsupported(val reason: String) : Detection

        /** The marker exists but is unreadable or references missing files/unknown devices. */
        data class Corrupt(val reason: String) : Detection
    }

    fun detect(projectRoot: Path): Detection {
        if (!Files.isDirectory(projectRoot)) {
            return Detection.Unsupported("目录不存在：$projectRoot")
        }
        val marker = configStore.configPath(projectRoot)
        if (!Files.exists(marker)) {
            return Detection.Unsupported("该目录没有 .gd32/project.json，不是 GD32 Assistant 工程")
        }
        val config = when (val loaded = configStore.load(projectRoot)) {
            is ProjectConfigStore.LoadResult.Success -> loaded.config
            ProjectConfigStore.LoadResult.Missing -> return Detection.Unsupported("缺少 .gd32/project.json")
            is ProjectConfigStore.LoadResult.Invalid -> return Detection.Corrupt(loaded.reason)
            else -> return Detection.Corrupt("未知的工程配置状态")
        }
        val device = deviceRepository.get(config.deviceId)
            ?: return Detection.Corrupt("工程使用的芯片不受支持：${config.deviceId}")
        if (device.templateId != config.templateId) {
            return Detection.Corrupt(
                "工程模板 ${config.templateId} 与芯片模板 ${device.templateId} 不一致",
            )
        }
        val missing = requiredFiles(projectRoot).filterNot { Files.isRegularFile(projectRoot.resolve(it)) }
        if (missing.isNotEmpty()) {
            return Detection.Corrupt("工程文件缺失：${missing.joinToString(", ")}")
        }
        return Detection.Supported(projectRoot, config, device)
    }

    /** Files a generated project must contain; used for both detection and post-generation checks. */
    fun requiredFiles(projectRoot: Path): List<String> = REQUIRED_FILES

    companion object {
        val REQUIRED_FILES = listOf(
            "CMakeLists.txt",
            "CMakePresets.json",
            "cmake/arm-none-eabi.cmake",
            "include/board.h",
            "include/gd32f30x_libopt.h",
            "src/main.c",
            "startup/startup_gd32f30x_hd.S",
            "ld/gd32f303cct6.ld",
            "openocd/gd32f303cc.cfg",
            "openocd/stlink.cfg",
            "openocd/cmsis-dap.cfg",
            "debug/gd32f303cc.gdb",
            "scripts/generate_startup.py",
            "scripts/verify_firmware.py",
            "scripts/verify_vendor.py",
            "third_party/manifest.json",
            "third_party/README.md",
        )
    }
}
