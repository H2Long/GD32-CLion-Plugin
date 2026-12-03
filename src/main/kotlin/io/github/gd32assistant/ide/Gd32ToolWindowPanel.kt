package io.github.gd32assistant.ide

import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.ProbeId
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.domain.ProjectConfigStore
import io.github.gd32assistant.domain.ProjectDetector
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.TaskReport
import io.github.gd32assistant.execution.CommandPlanner
import io.github.gd32assistant.execution.TaskBusyException
import io.github.gd32assistant.execution.TaskCoordinator
import io.github.gd32assistant.execution.TaskProgressListener
import io.github.gd32assistant.execution.TaskState
import io.github.gd32assistant.template.PresetManager
import io.github.gd32assistant.tools.EnvironmentReport
import io.github.gd32assistant.tools.EnvironmentReportRenderer
import io.github.gd32assistant.tools.ToolchainSettings
import java.awt.BorderLayout
import java.awt.Desktop
import java.awt.FlowLayout
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.DefaultListCellRenderer
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/**
 * Main GD32 Assistant tool window. Every MCU operation goes through one [TaskCoordinator] so menu
 * actions, buttons and shortcuts share the same single-task gate.
 */
class Gd32ToolWindowPanel(private val project: Project) : JPanel(BorderLayout()), Disposable {

    private val deviceRepository = DeviceRepository.fromResources()
    private val configStore = ProjectConfigStore()
    private val presetManager = PresetManager()
    private val planner = CommandPlanner()
    private val guideService = DebugGuideService(planner)
    private val logDirectory: Path =
        (project.basePath?.let { Path.of(it) } ?: Path.of(System.getProperty("java.io.tmpdir", "/tmp")))
            .resolve(".gd32/logs")
    private val coordinator = TaskCoordinator(planner = planner, logDirectory = logDirectory)

    private val projectLabel = JBLabel(" ")
    private val chipLabel = JBLabel(" ")
    private val reasonLabel = JBLabel(" ")
    private val statusLabel = JBLabel("就绪")
    private val clockCombo = JComboBox(ClockId.entries.toTypedArray()).apply { renderer = clockRenderer() }
    private val probeCombo = JComboBox(ProbeId.entries.toTypedArray()).apply { renderer = probeRenderer() }
    private val profileCombo = JComboBox(Profile.entries.toTypedArray()).apply {
        renderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean,
            ): java.awt.Component {
                val profile = value as? Profile
                return super.getListCellRendererComponent(list, profile?.displayName, index, isSelected, cellHasFocus)
            }
        }
    }

    private val buildButton = JButton("构建")
    private val checkButton = JButton("无板检查")
    private val flashButton = JButton("烧录…")
    private val debugButton = JButton("调试配置说明")
    private val openFirmwareButton = JButton("打开固件目录")
    private val applyConfigButton = JButton("应用工程设置")
    private val settingsButton = JButton("工具设置")
    private val cancelButton = JButton("取消当前任务").apply { isEnabled = false }
    private val checkToolsButton = JButton("检查工具")
    private val adoptButton = JButton("采用为 GD32 工程")
    private val newProjectButton = JButton("新建工程…")
    private val refreshButton = JButton("刷新")

    private val console: ConsoleView = TextConsoleBuilderFactory.getInstance().createBuilder(project).getConsole()
    private val outputQueue = ConcurrentLinkedQueue<String>()
    private val flushScheduled = AtomicBoolean(false)

    private var detection: ProjectDetector.Detection = ProjectDetector.Detection.Unsupported("尚未检测")
    private var lastReport: TaskReport? = null

    init {
        Disposer.register(this, console)
        buildButton.addActionListener { startBuild() }
        checkButton.addActionListener { startCheck() }
        flashButton.addActionListener { startFlash() }
        debugButton.addActionListener { showDebugGuide() }
        openFirmwareButton.addActionListener { openFirmwareDirectory() }
        applyConfigButton.addActionListener { applyProjectSettings() }
        settingsButton.addActionListener {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, Gd32SettingsConfigurable::class.java)
        }
        cancelButton.addActionListener {
            coordinator.cancel()
            status("正在取消当前任务…")
        }
        checkToolsButton.addActionListener { runToolCheck() }
        adoptButton.addActionListener { adoptProject() }
        newProjectButton.addActionListener { Gd32NewProjectAction.openWizard(project) }
        refreshButton.addActionListener { refresh() }

        add(createNorthPanel(), BorderLayout.NORTH)
        add(console.component, BorderLayout.CENTER)
        add(createSouthPanel(), BorderLayout.SOUTH)
        refresh()
    }

    private fun createNorthPanel(): JPanel {
        val info = FormBuilder.createFormBuilder()
            .addLabeledComponent(JBLabel("工程："), projectLabel)
            .addLabeledComponent(JBLabel("芯片："), chipLabel)
            .addLabeledComponent(JBLabel("时钟："), clockCombo)
            .addLabeledComponent(JBLabel("探针："), probeCombo)
            .addLabeledComponent(JBLabel("构建类型："), profileCombo)
            .addComponent(reasonLabel)
        val buttons = JPanel(FlowLayout(FlowLayout.LEFT, 6, 2)).apply {
            add(buildButton)
            add(checkButton)
            add(flashButton)
            add(debugButton)
            add(openFirmwareButton)
            add(applyConfigButton)
            add(checkToolsButton)
            add(adoptButton)
            add(cancelButton)
            add(refreshButton)
            add(settingsButton)
            add(newProjectButton)
        }
        return JPanel(BorderLayout()).apply {
            add(info.panel, BorderLayout.CENTER)
            add(buttons, BorderLayout.SOUTH)
            border = JBUI.Borders.emptyBottom(6)
        }
    }

    private fun createSouthPanel(): JPanel = JPanel(BorderLayout()).apply {
        add(statusLabel, BorderLayout.CENTER)
        border = JBUI.Borders.emptyTop(4)
    }

    private fun clockRenderer() = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean,
        ): java.awt.Component = super.getListCellRendererComponent(
            list, (value as? ClockId)?.displayName, index, isSelected, cellHasFocus,
        )
    }

    private fun probeRenderer() = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean,
        ): java.awt.Component = super.getListCellRendererComponent(
            list, (value as? ProbeId)?.displayName, index, isSelected, cellHasFocus,
        )
    }

    fun refresh() {
        if (project.isDisposed) return
        val base = project.basePath?.let { Path.of(it) }
        detection = if (base == null) {
            ProjectDetector.Detection.Unsupported("没有打开的工程目录")
        } else {
            detector().detect(base)
        }
        when (val current = detection) {
            is ProjectDetector.Detection.Supported -> {
                projectLabel.text = current.projectRoot.toString()
                chipLabel.text = "${current.device.displayName}（${current.device.summary}）"
                reasonLabel.text = " "
                clockCombo.selectedItem = current.config.clockId
                probeCombo.selectedItem = current.config.probeId
            }
            is ProjectDetector.Detection.Unsupported -> {
                projectLabel.text = project.basePath ?: "<未打开>"
                chipLabel.text = "—"
                reasonLabel.text = "无法识别为 GD32 工程：${current.reason}。可新建工程，或先创建再打开。"
            }
            is ProjectDetector.Detection.Corrupt -> {
                projectLabel.text = project.basePath ?: "<未打开>"
                chipLabel.text = "—"
                reasonLabel.text = "工程配置损坏：${current.reason}"
            }
        }
        val supported = detection is ProjectDetector.Detection.Supported
        listOf(buildButton, checkButton, flashButton, debugButton, openFirmwareButton, applyConfigButton)
            .forEach { it.isEnabled = supported }
        adoptButton.isEnabled = !supported && base != null && hasTemplateFiles(base)
        checkToolsButton.isEnabled = true
        statusLabel.text = "就绪"
    }

    private fun detector() = ProjectDetector(deviceRepository, configStore)

    private fun supported(): ProjectDetector.Detection.Supported? = detection as? ProjectDetector.Detection.Supported

    private fun tools() = ToolchainSettings.getInstance().snapshot()

    private fun profile(): Profile = profileCombo.selectedItem as? Profile ?: Profile.DEBUG

    // region tasks

    private fun startBuild() {
        val supported = supported() ?: return unsupportedHint()
        val profile = profile()
        startTask("构建 ${profile.displayName}") { listener ->
            coordinator.runBuild(supported.projectRoot, profile, tools(), listener)
        }
    }

    private fun startCheck() {
        val supported = supported() ?: return unsupportedHint()
        val profile = profile()
        startTask("无板检查 ${profile.displayName}") { listener ->
            coordinator.runCheck(supported.projectRoot, profile, tools(), listener)
        }
    }

    private fun startFlash() {
        val supported = supported() ?: return unsupportedHint()
        val profile = profile()
        val device = supported.device
        val config = supported.config
        val tools = tools()
        startTask("准备烧录 ${profile.displayName}") { listener ->
            val build = coordinator.runBuild(supported.projectRoot, profile, tools, listener)
            if (build.finalOutcome != Outcome.SUCCESS) return@startTask build
            val elf = planner.artifacts(supported.projectRoot, profile).elf
            val hash = if (Files.isRegularFile(Path.of(elf))) TaskCoordinator.sha256(Path.of(elf)) else ""
            if (hash.isEmpty()) {
                return@startTask build.copy(finalOutcome = Outcome.FAILED, message = "找不到待烧录的固件：$elf")
            }
            val summary = listOf(
                "型号：${device.displayName}（${device.packageName}）",
                "探针：${config.probeId.displayName}",
                "构建类型：${profile.displayName}",
                "ELF：$elf",
                "Flash 区间：0x%08X–0x%08X（%d KiB）".format(
                    device.flashOrigin, device.flashEndExclusive, device.flashBytes / 1024,
                ),
                "OpenOCD：${tools.openocdExecutable}",
                "OpenOCD scripts：${tools.openocdScripts}",
                "Board cfg：${supported.projectRoot}/openocd/${config.probeId.configFile}",
                "",
                "确认后将擦写目标 Flash 中的应用固件；取消不会启动任何硬件操作。",
            )
            var confirmed = false
            ApplicationManager.getApplication().invokeAndWait {
                confirmed = FlashConfirmDialog(project, summary).showAndGet()
            }
            if (!confirmed) {
                val cancelledReport = build.copy(
                    finalOutcome = Outcome.SUCCESS,
                    message = "已取消烧录，未执行任何硬件操作",
                )
                listener.onFinished(cancelledReport)
                return@startTask cancelledReport
            }
            status("烧录中…")
            coordinator.runFlash(supported.projectRoot, profile, tools, hash, listener)
        }
    }

    private fun startTask(title: String, action: (TaskProgressListener) -> TaskReport) {
        if (project.isDisposed) return
        if (coordinator.isBusy()) {
            status("已有任务在运行，请等待完成或先取消")
            Gd32Notifications.warn(project, "GD32 Assistant", "该工程已有任务在运行")
            return
        }
        FileDocumentManager.getInstance().saveAllDocuments()
        val listener = PanelProgressListener()
        try {
            ProgressManager.getInstance().run(object : Task.Backgroundable(project, "GD32 Assistant：$title", true) {
                override fun run(indicator: ProgressIndicator) {
                    val watcher = thread(isDaemon = true, name = "gd32-cancel-watcher") {
                        while (!indicator.isCanceled) {
                            Thread.sleep(150)
                        }
                        coordinator.cancel()
                    }
                    try {
                        action(listener)
                    } catch (e: TaskBusyException) {
                        listener.onOutput("\n${e.message}\n")
                    } catch (e: Exception) {
                        listener.onOutput("\n任务失败：${e.message}\n")
                        Gd32Notifications.error(project, "GD32 Assistant：$title", e.message ?: e.javaClass.name)
                    } finally {
                        watcher.interrupt()
                    }
                }
            })
        } catch (e: Exception) {
            status("任务启动失败：${e.message}")
        }
    }

    private inner class PanelProgressListener : TaskProgressListener {
        override fun onState(state: TaskState, message: String) {
            SwingUtilities.invokeLater {
                if (project.isDisposed) return@invokeLater
                cancelButton.isEnabled = state !in setOf(
                    TaskState.IDLE, TaskState.SUCCEEDED, TaskState.FAILED, TaskState.CANCELLED, TaskState.TIMED_OUT,
                )
                status("${stateName(state)}：$message")
            }
        }

        override fun onStepStarted(step: io.github.gd32assistant.execution.PlannedStep) {
            output("\n=== ${step.name} ===\n")
        }

        override fun onOutput(text: String) {
            output(text)
        }

        override fun onFinished(report: TaskReport) {
            lastReport = report
            SwingUtilities.invokeLater {
                if (project.isDisposed) return@invokeLater
                cancelButton.isEnabled = false
                val summary = when (report.finalOutcome) {
                    Outcome.SUCCESS -> "成功：${report.message}"
                    Outcome.CANCELLED -> "已取消"
                    Outcome.TIMED_OUT -> "超时"
                    else -> "失败：${report.message}"
                }
                status(summary)
                when (report.finalOutcome) {
                    Outcome.SUCCESS -> Gd32Notifications.info(project, "GD32 Assistant", summary)
                    Outcome.CANCELLED -> Gd32Notifications.warn(project, "GD32 Assistant", summary)
                    else -> Gd32Notifications.error(project, "GD32 Assistant", summary)
                }
                if (report.finalOutcome != Outcome.SUCCESS) {
                    report.steps.lastOrNull()?.let { step ->
                        if (step.result.logPath.isNotEmpty()) {
                            output("\n完整日志：${step.result.logPath}\n")
                        }
                    }
                }
            }
        }
    }

    private fun output(text: String) {
        outputQueue.add(text)
        if (flushScheduled.compareAndSet(false, true)) {
            SwingUtilities.invokeLater { drainOutput() }
        }
    }

    private fun drainOutput() {
        flushScheduled.set(false)
        val builder = StringBuilder()
        while (true) {
            val next = outputQueue.poll() ?: break
            builder.append(next)
        }
        if (builder.isEmpty()) return
        if (project.isDisposed) return
        console.print(builder.toString(), ConsoleViewContentType.NORMAL_OUTPUT)
    }

    // endregion

    // region commands

    private fun applyProjectSettings() {
        val supported = supported() ?: return unsupportedHint()
        val clock = clockCombo.selectedItem as? ClockId ?: return
        val probe = probeCombo.selectedItem as? ProbeId ?: return
        val updated = supported.config.copy(clockId = clock, probeId = probe)
        try {
            configStore.save(supported.projectRoot, updated)
            when (val result = presetManager.writeToProject(supported.projectRoot, updated, tools())) {
                is PresetManager.WriteResult.Rejected -> {
                    Gd32Notifications.error(project, "GD32 Assistant", result.message)
                    return
                }
                is PresetManager.WriteResult.Written -> Gd32Notifications.info(
                    project, "GD32 Assistant",
                    "工程设置已保存（${clock.displayName} / ${probe.displayName}）。构建目录与预设已更新，请重新配置/构建。",
                )
                PresetManager.WriteResult.Unchanged -> Gd32Notifications.info(
                    project, "GD32 Assistant", "工程设置与预设没有变化。",
                )
            }
            refresh()
            status("需要重新配置：预设已更新，请重新构建")
        } catch (e: Exception) {
            Gd32Notifications.error(project, "GD32 Assistant", "保存工程设置失败：${e.message}")
        }
    }

    private fun showDebugGuide() {
        val supported = supported() ?: return unsupportedHint()
        val guide = guideService.build(
            supported.projectRoot, supported.config, supported.device, tools(), profile(),
        )
        val text = buildString {
            guide.lines.forEach { appendLine(it) }
            if (guide.notes.isNotEmpty()) {
                appendLine()
                appendLine("注意事项：")
                guide.notes.forEach { appendLine("- $it") }
            }
        }
        TextDialog(project, "GD32 调试配置说明（${profile().displayName}）", text).show()
    }

    private fun openFirmwareDirectory() {
        val supported = supported() ?: return unsupportedHint()
        val dir = planner.buildDirectory(supported.projectRoot, profile())
        if (!Files.isDirectory(dir)) {
            Gd32Notifications.warn(project, "GD32 Assistant", "尚未构建：$dir")
            return
        }
        try {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(dir.toFile())
            } else {
                TextDialog(project, "固件目录", dir.toString()).show()
            }
        } catch (e: Exception) {
            TextDialog(project, "固件目录（无法自动打开）", dir.toString()).show()
        }
        LocalFileSystem.getInstance().refreshAndFindFileByPath(dir.toString())
    }

    /** Environment check from the tool window; read-only and never touches a probe. */
    private fun runToolCheck() {
        if (coordinator.isBusy()) {
            status("已有任务在运行，工具检查会在任务结束后可用")
            return
        }
        output("\n=== 工具环境检查（只读，不连接开发板）===\n")
        val tools = tools()
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "GD32 Assistant：检查工具", true) {
            override fun run(indicator: ProgressIndicator) {
                val report = io.github.gd32assistant.tools.ToolDetector(
                    io.github.gd32assistant.execution.DefaultProcessRunner(),
                ).detect(tools) { indicator.isCanceled }
                output(EnvironmentReportRenderer.render(report))
                SwingUtilities.invokeLater { status(report.summary) }
            }
        })
    }

    /** Explicit adoption of an existing template-based project: user action + marker + presets. */
    private fun adoptProject() {
        val base = project.basePath?.let { Path.of(it) } ?: return
        if (!hasTemplateFiles(base)) {
            Gd32Notifications.warn(project, "GD32 Assistant", "关键模板文件不全，无法采用为 GD32 工程")
            return
        }
        val device = deviceRepository.all().first()
        val answer = com.intellij.openapi.ui.Messages.showYesNoDialog(
            project,
            "将 ${base} 标记为 GD32 Assistance 工程？\n\n" +
                "将写入 .gd32/project.json，并在 CMakeUserPresets.json 中增加插件管理的预设。\n" +
                "不会修改已有源码；若存在同名非插件预设会停止并说明。",
            "采用为 GD32 工程",
            "采用",
            "取消",
            com.intellij.openapi.ui.Messages.getQuestionIcon(),
        )
        if (answer != com.intellij.openapi.ui.Messages.YES) return
        val config = ProjectConfig(
            templateId = device.templateId,
            deviceId = device.id,
            clockId = device.defaultClock,
            probeId = device.defaultProbe,
        )
        try {
            configStore.save(base, config)
            when (val result = presetManager.writeToProject(base, config, tools())) {
                is PresetManager.WriteResult.Rejected -> {
                    configStore.configPath(base).toFile().delete()
                    Gd32Notifications.error(project, "GD32 Assistant", result.message)
                    return
                }
                else -> Unit
            }
            refresh()
            Gd32Notifications.info(project, "GD32 Assistant", "已采用为 GD32 工程：$base")
        } catch (e: Exception) {
            Gd32Notifications.error(project, "GD32 Assistant", "采用工程失败：${e.message}")
        }
    }

    private fun hasTemplateFiles(root: Path): Boolean =
        ProjectDetector.REQUIRED_FILES.all { Files.isRegularFile(root.resolve(it)) }

    private fun unsupportedHint() {
        Gd32Notifications.warn(project, "GD32 Assistant", "当前工程不是 GD32 Assistant 工程，已禁用 MCU 操作")
    }

    private fun status(text: String?) {
        if (text != null) statusLabel.text = text
        invalidate()
    }

    private fun stateName(state: TaskState): String = when (state) {
        TaskState.IDLE -> "空闲"
        TaskState.PREPARING -> "准备"
        TaskState.CONFIGURING -> "配置"
        TaskState.BUILDING -> "构建"
        TaskState.CHECKING -> "检查"
        TaskState.WAITING_FOR_FLASH_CONFIRM -> "等待确认"
        TaskState.FLASHING -> "烧录"
        TaskState.SUCCEEDED -> "成功"
        TaskState.FAILED -> "失败"
        TaskState.CANCELLED -> "已取消"
        TaskState.TIMED_OUT -> "超时"
    }

    override fun dispose() {
        coordinator.cancel()
        outputQueue.clear()
    }
}
