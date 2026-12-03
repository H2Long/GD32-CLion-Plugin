package io.github.gd32assistant.wizard

import io.github.gd32assistant.domain.DeviceDefinition
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.template.PresetManager
import io.github.gd32assistant.template.ProjectGenerator
import io.github.gd32assistant.template.ResourceTemplateSource
import io.github.gd32assistant.tools.ToolchainSettings
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.nio.file.Path

/**
 * The single domain use case behind every new-project entry point (native CLion wizard and the
 * Tools dialog). Both pass the same [ProjectConfig] and therefore generate identical facts.
 *
 * The native wizard hands over a directory that the IDE already created and opened; generation is
 * additive and never overwrites host-owned metadata. The Tools dialog keeps the stricter
 * "target must not exist or be empty" contract.
 */
class CreateGd32ProjectUseCase(
    private val configStore: io.github.gd32assistant.domain.ProjectConfigStore =
        io.github.gd32assistant.domain.ProjectConfigStore(),
    private val presetManager: PresetManager = PresetManager(),
    private val templateSourceFactory: (String) -> io.github.gd32assistant.template.TemplateSource =
        { ResourceTemplateSource(it) },
) {

    data class Result(
        val projectRoot: Path,
        val fileCount: Int,
        val presetsWritten: Boolean,
        val warnings: List<String>,
    )

    fun create(
        projectRoot: Path,
        config: ProjectConfig,
        tools: ToolchainSnapshot = ToolchainSettings.getInstance().snapshot(),
        hostPreparedTarget: Boolean = true,
        isCancelled: () -> Boolean = { false },
    ): Result {
        val absolute = projectRoot.toAbsolutePath().normalize()
        val name = absolute.fileName?.toString()
            ?: throw ProjectGenerator.GenerationException("目标目录无效：$projectRoot")
        val parent = absolute.parent
            ?: throw ProjectGenerator.GenerationException("目标目录不能是文件系统根目录：$projectRoot")
        val generator = ProjectGenerator(
            templateSource = templateSourceFactory(config.templateId),
            configStore = configStore,
            presetManager = presetManager,
        )
        val request = ProjectGenerator.Request(
            projectName = name,
            parentDirectory = parent,
            config = config,
            tools = tools,
            hostPreparedTarget = hostPreparedTarget,
        )
        val result = generator.generate(request, isCancelled)
        return Result(result.projectRoot, result.fileCount, result.presetsWritten, result.warnings)
    }

    companion object {
        /**
         * Validates the immutable configuration chosen in the wizard. The current first release
         * only supports the bundled template and device, so a mismatch is rejected instead of
         * silently generating something else.
         */
        fun validate(config: ProjectConfig, devices: DeviceRepository = DeviceRepository.fromResources()): List<String> {
            val device: DeviceDefinition = devices.get(config.deviceId)
                ?: return listOf("不支持的芯片：${config.deviceId}")
            val issues = mutableListOf<String>()
            if (device.templateId != config.templateId) {
                issues += "芯片 ${device.displayName} 只能使用模板 ${device.templateId}"
            }
            if (config.clockId !in device.supportedClocks) {
                issues += "时钟 ${config.clockId.displayName} 不受模板 ${device.templateId} 支持"
            }
            if (config.probeId !in device.supportedProbes) {
                issues += "探针 ${config.probeId.displayName} 不受模板 ${device.templateId} 支持"
            }
            return issues
        }
    }
}
