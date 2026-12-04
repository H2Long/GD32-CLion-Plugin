package io.github.gd32assistant.ide

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.domain.ProjectDetector
import io.github.gd32assistant.execution.CommandPlanner
import io.github.gd32assistant.execution.DefaultProcessRunner
import io.github.gd32assistant.state.Gd32ProjectService
import io.github.gd32assistant.tasks.Availability
import io.github.gd32assistant.tasks.ExecutorKey
import io.github.gd32assistant.tasks.TaskDefinition
import io.github.gd32assistant.tasks.TaskEffect
import io.github.gd32assistant.tasks.TaskRegistry
import io.github.gd32assistant.template.PresetManager
import io.github.gd32assistant.tools.EnvironmentReportRenderer
import io.github.gd32assistant.tools.ToolDetector
import java.awt.Desktop
import java.nio.file.Files
import java.nio.file.Path

/**
 * Single dispatcher for every GD32 task entry point (tree, menus, toolbar, shortcuts). UI-only
 * tasks are handled here; command tasks go through [Gd32ProjectService], which owns the task gate.
 */
class Gd32TaskDispatcher(private val project: Project) {

    private val service = Gd32ProjectService.getInstance(project)

    fun availability(id: String): Availability {
        val definition = TaskRegistry.byId(id) ?: return Availability.Disabled("未知任务：$id")
        return service.availability(definition)
    }

    fun execute(id: String) {
        val definition = TaskRegistry.byId(id) ?: run {
            Gd32Notifications.warn(project, "GD32 Assistant", "未知任务：$id")
            return
        }
        val availability = service.availability(definition)
        if (availability is Availability.Disabled) {
            Gd32Ui.showDisabled(project, availability.reason)
            return
        }
        if (definition.effects.contains(TaskEffect.MUTATE_BUILD) && !confirmDraft(definition)) return

        when (definition.executorKey) {
            ExecutorKey.NEW_PROJECT -> Gd32NewProjectAction.openWizard(project)
            ExecutorKey.ADOPT_PROJECT -> adoptProject()
            ExecutorKey.CHECK_TOOLS -> runToolCheck()
            ExecutorKey.EXPORT_DIAGNOSTICS -> exportDiagnostics()
            ExecutorKey.OPEN_FIRMWARE -> openFirmwareDirectory()
            ExecutorKey.OPEN_LOG -> openLog()
            ExecutorKey.HELP -> showHelp()
            ExecutorKey.DEBUG_GUIDE -> showDebugGuide()
            ExecutorKey.OPEN_MONITOR -> openMonitor()
            ExecutorKey.STOP_MONITOR -> stopMonitor()
            ExecutorKey.REFRESH -> service.refresh()
            else -> service.runTask(definition)
        }
    }

    private fun confirmDraft(definition: TaskDefinition): Boolean {
        val dirty = service.dirtyDraftGuards()
        if (dirty.isEmpty()) return true
        val labels = dirty.joinToString("、") { it.label }
        val choice = Messages.showYesNoCancelDialog(
            project,
            "「$labels」有未保存的修改。\n\n" +
                "应用并继续：先保存配置再执行任务。\n" +
                "使用已保存配置：保留草稿，但本次任务按磁盘上的配置执行。\n" +
                "取消：不执行任务。",
            "未保存的修改",
            "应用并继续",
            "使用已保存配置",
            "取消",
            Messages.getWarningIcon(),
        )
        return when (choice) {
            Messages.YES -> dirty.all { it.apply() }
            Messages.NO -> true
            else -> false
        }
    }

    private fun adoptProject() {
        val base = project.basePath?.let { Path.of(it) } ?: return
        val missing = ProjectDetector.REQUIRED_FILES.filterNot { Files.isRegularFile(base.resolve(it)) }
        if (missing.isNotEmpty()) {
            Gd32Notifications.warn(
                project,
                "GD32 Assistant",
                "关键模板文件不完整，不能猜芯片或强行采用。缺少：${missing.take(5).joinToString(", ")}",
            )
            return
        }
        if (!io.github.gd32assistant.template.LegacyTemplateAdoption.recognizes(base)) {
            Gd32Notifications.warn(project, "GD32 Assistant",
                "只有内存布局、启动文件和 OpenOCD 配置均匹配原始 CCT6 模板的工程可以采用。其他型号请新建工程并迁移源码。")
            return
        }
        val device = DeviceRepository.fromResources().require("gd32f303cct6")
        val answer = Messages.showYesNoDialog(
            project,
            "将 ${base} 采用为 GD32 Assistant 工程？\n\n" +
                "将写入 .gd32/project.json，并在 CMakeUserPresets.json 中增加插件管理的预设。\n" +
                "不会修改现有源码；同名非插件预设会停止并说明。\n\n" +
                "芯片按模板固定为 ${device.displayName}，不能在这一步猜其他型号。",
            "采用为 GD32 工程",
            "采用",
            "取消",
            Messages.getQuestionIcon(),
        )
        if (answer != Messages.YES) return
        val config = ProjectConfig(
            templateId = device.templateId,
            deviceId = device.id,
            clockId = device.defaultClock,
            probeId = device.defaultProbe,
        )
        val transaction = io.github.gd32assistant.configuration.ProjectConfigurationTransaction()
        val (configStamp, presetsStamp) = transaction.stamp(base)
        when (val result = transaction.apply(
            projectRoot = base,
            newConfig = config,
            tools = service.snapshot().tools,
            expectedConfig = configStamp,
            expectedPresets = presetsStamp,
        )) {
            is io.github.gd32assistant.configuration.ProjectConfigurationTransaction.Result.Success -> {
                service.refresh()
                Gd32Notifications.info(project, "GD32 Assistant", "已采用为 GD32 工程：$base")
            }

            is io.github.gd32assistant.configuration.ProjectConfigurationTransaction.Result.Conflict ->
                Gd32Notifications.error(project, "GD32 Assistant", result.message)

            is io.github.gd32assistant.configuration.ProjectConfigurationTransaction.Result.Failed ->
                Gd32Notifications.error(project, "GD32 Assistant", result.message)
            else -> Gd32Notifications.error(project, "GD32 Assistant", "未知的配置事务结果")
        }
    }

    private fun runToolCheck() {
        val snapshot = service.snapshot()
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "GD32 Assistant：检查工具", true) {
            override fun run(indicator: ProgressIndicator) {
                val report = ToolDetector(DefaultProcessRunner()).detect(snapshot.tools) { indicator.isCanceled }
                val text = EnvironmentReportRenderer.render(report)
                service.outputStore.append(io.github.gd32assistant.state.OutputKind.SYSTEM, "\n=== 工具环境检查 ===\n$text")
                com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) TextDialog(project, "GD32 工具环境检查", text).show()
                }
            }
        })
    }

    private fun exportDiagnostics() {
        val snapshot = service.snapshot()
        val builder = StringBuilder()
        builder.appendLine("GD32 Assistant 诊断（白名单字段）")
        builder.appendLine("插件: io.github.gd32assistant.clion")
        builder.appendLine("IDE: ${com.intellij.openapi.application.ApplicationInfo.getInstance().fullApplicationName}")
        builder.appendLine("OS: ${System.getProperty("os.name")} ${System.getProperty("os.version")} ${System.getProperty("os.arch")}")
        builder.appendLine("工程名称: ${project.name}")
        builder.appendLine("构建类型: ${snapshot.profile.displayName}")
        builder.appendLine("芯片: ${snapshot.device?.displayName ?: "<未识别>"}")
        builder.appendLine("模板: ${snapshot.config?.templateId ?: "<未识别>"}")
        builder.appendLine("时钟: ${snapshot.config?.clockId?.displayName ?: "-"}")
        builder.appendLine("探针: ${snapshot.config?.probeId?.displayName ?: "-"}")
        builder.appendLine("工程是否已脱敏: 是（不包含绝对路径与源码内容）")
        builder.appendLine()
        builder.appendLine("工具路径:")
        val tools = snapshot.tools
        builder.appendLine("  CMake: ${tools.cmakeExecutable.ifBlank { "<未配置>" }}")
        builder.appendLine("  CTest: ${tools.resolvedCtest().ifBlank { "<未配置>" }}")
        builder.appendLine("  Ninja: ${tools.ninjaExecutable.ifBlank { "<未配置>" }}")
        builder.appendLine("  Arm GCC: ${tools.armGccRoot.ifBlank { "<未配置>" }}")
        builder.appendLine("  OpenOCD: ${tools.openocdExecutable.ifBlank { "<未配置>" }}")
        val text = builder.toString()
        val descriptor = FileSaverDescriptor("导出 GD32 诊断", "保存为文本文件", "txt")
        val wrapper = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
        val file = wrapper.save(null as VirtualFile?, "gd32-diagnostics.txt")?.file ?: return
        runCatching { Files.writeString(file.toPath(), text) }
            .onSuccess { Gd32Notifications.info(project, "GD32 Assistant", "已导出诊断：$file") }
            .onFailure { Gd32Notifications.error(project, "GD32 Assistant", "导出失败：${it.message}") }
    }

    private fun openFirmwareDirectory() {
        val root = project.basePath?.let { Path.of(it) } ?: return
        val dir = CommandPlanner().buildDirectory(root, service.snapshot().profile)
        if (!Files.isDirectory(dir)) {
            Gd32Notifications.warn(project, "GD32 Assistant", "当前构建类型尚未生成固件目录：$dir")
            return
        }
        openPath(dir)
    }

    private fun openLog() {
        val log = service.lastLogPath()?.let { Path.of(it) }
        if (log != null && Files.isRegularFile(log)) {
            openPath(log)
            return
        }
        val root = project.basePath?.let { Path.of(it) } ?: return
        val dir = root.resolve(".gd32/logs")
        if (Files.isDirectory(dir)) openPath(dir) else Gd32Notifications.warn(project, "GD32 Assistant", "还没有任务日志")
    }

    private fun openPath(path: Path) {
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)
        runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(path.toFile())
        }.onFailure { msg ->
            TextDialog(project, "路径", "${path}\n\n无法自动打开：${msg.message}").show()
        }
    }

    private fun showDebugGuide() {
        val snapshot = service.snapshot()
        val supported = snapshot.detection as? ProjectDetector.Detection.Supported ?: return
        val guide = DebugGuideService(CommandPlanner()).build(
            supported.projectRoot,
            supported.config,
            supported.device,
            snapshot.tools,
            snapshot.profile,
        )
        val text = buildString {
            guide.lines.forEach { appendLine(it) }
            if (guide.notes.isNotEmpty()) {
                appendLine()
                appendLine("注意事项：")
                guide.notes.forEach { appendLine("- $it") }
            }
        }
        TextDialog(project, "GD32 调试配置说明（${snapshot.profile.displayName}）", text).show()
    }

    private fun showHelp() {
        val text = """
            GD32 Assistant 使用说明

            - 新建工程：欢迎页 / File → New → Project 选择 Embedded → GD32；
              Tools → 新建 GD32 工程 仍可用。
            - 任务树：单击选中，双击或 Enter 执行；分组单击展开/折叠。
            - 构建类型：Debug / Release 是插件受管构建上下文，切换不会自动执行任务。
            - 烧录：必须显式确认摘要，确认期间占用任务门禁；取消是 CANCELLED，不是成功。
            - 串口监视：与构建可并行；烧录前会提示先停止监视。
            - 工具设置：Settings → Tools → GD32 Assistant（本机路径，不写入工程）。
            - 工程配置：时钟/探针写入 .gd32/project.json 与受管 CMake 预设；应用后需要重新配置。

            当前支持范围：Linux、CLion 262、GD32F303 六种型号、内置 gd32f303cc-v1 模板、
            ST-Link / CMSIS-DAP、ARM GNU Toolchain + CMake + Ninja。没有开发板时
            Flash/真实串口/图形调试为 NOT_RUN；PTY 测试不等同于真实硬件验证。
        """.trimIndent()
        TextDialog(project, "GD32 Assistant 使用说明", text).show()
    }

    private fun openMonitor() {
        val settings = service.localSerialSettings()
        if (settings.port.isBlank()) {
            Gd32Ui.showDisabled(project, "请先在“设置”页选择监视串口（本机设置，不会写入工程）。")
            return
        }
        val error = service.startSerial(settings)
        if (error != null) {
            Gd32Notifications.error(project, "GD32 Assistant", error)
        } else {
            Gd32Notifications.info(project, "GD32 Assistant", "已打开串口 ${settings.port} @ ${settings.baud}")
        }
    }

    private fun stopMonitor() {
        if (!service.serialSnapshot().open) {
            Gd32Ui.showDisabled(project, "当前没有打开的串口监视")
            return
        }
        service.stopSerial()
        Gd32Notifications.info(project, "GD32 Assistant", "串口监视已停止")
    }
}
