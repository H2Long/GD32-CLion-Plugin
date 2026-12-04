package io.github.gd32assistant.ide

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.options.ShowSettingsUtil
import io.github.gd32assistant.state.Gd32ProjectService
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.state.ProjectSnapshot
import javax.swing.DefaultListCellRenderer
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JList

/** Shared, theme-aware UI helpers for the four pages. */
object Gd32Ui {

    fun taskIcon(key: String): Icon = when (key) {
        "build" -> AllIcons.Actions.Compile
        "configure" -> AllIcons.Actions.BuildLoadChanges
        "reconfigure" -> AllIcons.Actions.BuildAutoReloadChanges
        "rebuild" -> AllIcons.Actions.Rebuild
        "clean" -> AllIcons.Actions.GC
        "delete" -> AllIcons.General.Delete
        "check" -> AllIcons.Actions.SetDefault
        "tools" -> AllIcons.General.Settings
        "flash" -> AllIcons.Actions.Download
        "flashMonitor" -> AllIcons.Actions.Upload
        "debug" -> AllIcons.Debugger.Console
        "terminal" -> AllIcons.Nodes.Console
        "stop" -> AllIcons.Actions.Suspend
        "size" -> AllIcons.Nodes.Artifact
        "sizeBuild" -> AllIcons.Actions.PreviewDetails
        "folder" -> AllIcons.Nodes.Folder
        "log" -> AllIcons.Actions.ListFiles
        "export" -> AllIcons.General.Export
        "new" -> AllIcons.Actions.New
        "adopt" -> AllIcons.Actions.Edit
        "help" -> AllIcons.Actions.Help
        "refresh" -> AllIcons.Actions.Refresh
        else -> AllIcons.Nodes.Module
    }

    fun profileRenderer(): DefaultListCellRenderer = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean,
        ): java.awt.Component = super.getListCellRendererComponent(
            list,
            (value as? Profile)?.displayName ?: value,
            index,
            isSelected,
            cellHasFocus,
        )
    }

    fun chipSummary(snapshot: ProjectSnapshot): String {
        val device = snapshot.device ?: return "尚未识别芯片"
        return "${device.displayName} · ${device.summary}"
    }

    fun configSummary(snapshot: ProjectSnapshot): String {
        val config = snapshot.config ?: return "—"
        return "${config.clockId.displayName} · ${config.probeId.displayName}"
    }

    fun mutedLabel(text: String = " "): JBLabel = JBLabel(text).apply {
        foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
    }

    fun sectionTitle(text: String): JBLabel = JBLabel(text).apply {
        font = font.deriveFont(font.style or java.awt.Font.BOLD)
    }

    fun emptyGap(): java.awt.Component = javax.swing.Box.createVerticalStrut(JBUI.scale(8))

    fun statusColor(): java.awt.Color = JBColor.namedColor("Label.infoForeground", JBColor.GRAY)

    fun showDisabled(project: Project, reason: String) {
        if (reason.contains("全局工具设置") || reason.startsWith("未配置") || reason.startsWith("未找到 CTest")) {
            if (Messages.showYesNoDialog(project,
                    "$reason\n\n打开工具设置后可自动检测本机工具，检查当前配置并点击 Apply。",
                    "配置 GD32 开发工具", "打开工具设置…", "取消", Messages.getInformationIcon()) == Messages.YES) {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, Gd32SettingsConfigurable::class.java)
                Gd32ProjectService.getInstance(project).refresh()
            }
            return
        }
        Messages.showInfoMessage(project, reason, "任务暂不可用")
    }

    fun stateLabel(state: io.github.gd32assistant.execution.TaskState): String = when (state) {
        io.github.gd32assistant.execution.TaskState.IDLE -> "就绪"
        io.github.gd32assistant.execution.TaskState.PREPARING -> "准备"
        io.github.gd32assistant.execution.TaskState.CONFIGURING -> "配置"
        io.github.gd32assistant.execution.TaskState.CLEANING -> "清理"
        io.github.gd32assistant.execution.TaskState.BUILDING -> "构建"
        io.github.gd32assistant.execution.TaskState.CHECKING -> "检查"
        io.github.gd32assistant.execution.TaskState.SIZE_ANALYSIS -> "大小分析"
        io.github.gd32assistant.execution.TaskState.WAITING_FOR_FLASH_CONFIRM -> "等待烧录确认"
        io.github.gd32assistant.execution.TaskState.FLASHING -> "烧录"
        io.github.gd32assistant.execution.TaskState.MONITORING -> "监视中"
        io.github.gd32assistant.execution.TaskState.SUCCEEDED -> "成功"
        io.github.gd32assistant.execution.TaskState.FAILED -> "失败"
        io.github.gd32assistant.execution.TaskState.CANCELLED -> "已取消"
        io.github.gd32assistant.execution.TaskState.TIMED_OUT -> "超时"
        io.github.gd32assistant.execution.TaskState.SKIPPED -> "已跳过"
        else -> "未知状态"
    }
}
