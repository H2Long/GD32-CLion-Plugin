package io.github.gd32assistant.ide.pages

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import io.github.gd32assistant.configuration.ProjectConfigurationTransaction
import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.ProbeId
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.domain.ProjectDetector
import io.github.gd32assistant.ide.Gd32Ui
import io.github.gd32assistant.ide.TextDialog
import io.github.gd32assistant.state.DraftGuard
import io.github.gd32assistant.state.Gd32ProjectService
import io.github.gd32assistant.state.ProjectSnapshot
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.DefaultListCellRenderer
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities

/**
 * Project configuration tab. Edits are drafts until Apply; Apply commits project.json and the
 * managed CMake presets through [ProjectConfigurationTransaction] (conflict detection + rollback).
 */
class ProjectConfigPage(
    private val project: Project,
    private val service: Gd32ProjectService,
) : JPanel(BorderLayout()), Disposable, DraftGuard {

    override val label: String = "工程配置"

    private val transaction = ProjectConfigurationTransaction()
    private val chipLabel = JBLabel(" ")
    private val templateLabel = Gd32Ui.mutedLabel()
    private val clockCombo = JComboBox(ClockId.entries.toTypedArray()).apply {
        renderer = renderer { (it as? ClockId)?.displayName }
    }
    private val probeCombo = JComboBox(ProbeId.entries.toTypedArray()).apply {
        renderer = renderer { (it as? ProbeId)?.displayName }
    }
    private val clockNote = Gd32Ui.mutedLabel()
    private val swdLabel = Gd32Ui.mutedLabel()
    private val startupLabel = Gd32Ui.mutedLabel()
    private val presetLabel = Gd32Ui.mutedLabel()
    private val stateLabel = Gd32Ui.mutedLabel(" ")
    private val applyButton = JButton("应用")
    private val resetButton = JButton("重置")
    private val diffButton = JButton("查看差异")
    private val content = JPanel(BorderLayout())

    private var snapshot: ProjectSnapshot = service.snapshot()
    private var saved: ProjectConfig? = null
    private var expectedStamps: Pair<ProjectConfigurationTransaction.FileStamp, ProjectConfigurationTransaction.FileStamp>? = null
    private var loading = true
    private var dirty = false
    private var contentMode: String? = null

    init {
        border = JBUI.Borders.empty(10)
        add(JBScrollPane(content).apply {
            border = JBUI.Borders.empty()
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
        }, BorderLayout.CENTER)
        add(createButtons(), BorderLayout.SOUTH)
        installDirtyTracking()
        applyButton.addActionListener { applyDraft() }
        resetButton.addActionListener { reloadFromSaved() }
        diffButton.addActionListener { showDiff() }
        service.registerDraftGuard(this)
        service.addListener(this) { onSnapshot(it) }
    }

    private fun createContent(supported: ProjectDetector.Detection.Supported?): JComponent {
        if (supported == null) {
            return JPanel(BorderLayout()).apply {
                border = JBUI.Borders.empty(12)
                add(Gd32Ui.sectionTitle("当前项目没有可编辑的 GD32 配置"), BorderLayout.NORTH)
                add(wrappingText("请在“任务”页新建或采用一个 GD32 工程；这里不会猜测芯片，也不会把任意 CMake 工程标成 GD32。"), BorderLayout.CENTER)
            }
        }
        val device = supported.device
        chipLabel.text = "${device.displayName}  ·  ${device.summary}"
        templateLabel.text = "模板 ${supported.config.templateId}  ·  启动地址 0x${device.flashOrigin.toString(16).uppercase()}"
        swdLabel.text = "SWD 时钟 ${device.openocd.adapterSpeedKHz} kHz（模板默认，暂不可改）"
        startupLabel.text = "Flash ${device.flashBytes / 1024} KiB  ·  SRAM ${device.ramBytes / 1024} KiB  ·  栈预留 ${device.stackBytes / 1024} KiB"
        val form = FormBuilder.createFormBuilder()
            .addComponent(chipLabel.apply { font = font.deriveFont(font.style or java.awt.Font.BOLD) })
            .addComponent(startupLabel)
            .addSeparator()
            .addLabeledComponent(JBLabel("时钟模式："), clockCombo)
            .addComponent(clockNote)
            .addLabeledComponent(JBLabel("调试探针："), probeCombo)
            .addComponent(swdLabel)
            .addComponent(templateLabel)
            .addSeparator()
            .addComponent(Gd32Ui.sectionTitle("输出与预设"))
            .addComponent(presetLabel)
            .addComponent(stateLabel)
            .addComponent(
                Gd32Ui.mutedLabel(
                    "时钟和探针修改会同步写入 .gd32/project.json 与 CMakeUserPresets.json；应用后需要重新配置。" +
                        "不会修改 src/main.c、board.h 或用户同名预设。",
                ),
            )
            .panel
        return JPanel(BorderLayout()).apply { add(form, BorderLayout.NORTH) }
    }

    private fun createButtons(): JComponent = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.emptyTop(6)
        add(JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
            add(diffButton)
            add(resetButton)
            add(applyButton)
        }, BorderLayout.EAST)
    }

    private fun installDirtyTracking() {
        clockCombo.addActionListener { updateDirty() }
        probeCombo.addActionListener { updateDirty() }
    }

    private fun onSnapshot(next: ProjectSnapshot) {
        snapshot = next
        SwingUtilities.invokeLater {
            if (project.isDisposed) return@invokeLater
            val supported = next.detection as? ProjectDetector.Detection.Supported
            if (supported == null) {
                if (contentMode != "empty") {
                    contentMode = "empty"
                    content.removeAll()
                    content.add(createContent(null), BorderLayout.NORTH)
                }
                applyButton.isEnabled = false
                resetButton.isEnabled = false
                diffButton.isEnabled = false
                chipLabel.text = " "
                content.revalidate()
                content.repaint()
                return@invokeLater
            }
            val savedConfig = supported.config
            if (saved == null || saved != savedConfig) {
                saved = savedConfig
                if (!dirty) {
                    loading = true
                    clockCombo.selectedItem = savedConfig.clockId
                    probeCombo.selectedItem = savedConfig.probeId
                    loading = false
                }
                expectedStamps = transaction.stamp(supported.projectRoot)
            }
            if (contentMode != "supported") {
                contentMode = "supported"
                content.removeAll()
                content.add(createContent(supported), BorderLayout.NORTH)
                content.revalidate()
                content.repaint()
            }
            updateClockNote()
            updatePresetLabel(supported)
            updateDirty()
            content.revalidate()
            content.repaint()
        }
    }

    private fun updatePresetLabel(supported: ProjectDetector.Detection.Supported) {
        presetLabel.text = "插件受管预设：gd32-assistant-debug / gd32-assistant-release"
        stateLabel.text = when {
            dirty -> "有未保存修改；应用后需要重新配置"
            snapshot.needsReconfigure -> "配置已应用，等待重新配置"
            snapshot.artifact?.stale == true -> "固件可能已过期；建议重新构建"
            else -> "配置与磁盘一致"
        }
    }

    private fun updateClockNote() {
        val clock = clockCombo.selectedItem as? ClockId
        clockNote.text = when {
            clock == null -> " "
            clock.requiresExternalCrystal -> "⚠ 须确认板上晶振为 8 MHz，否则系统时钟不正确"
            else -> clock.note
        }
    }

    private fun updateDirty() {
        if (loading) return
        val base = saved ?: run {
            dirty = false
            applyButton.isEnabled = false
            diffButton.isEnabled = false
            return
        }
        val current = ProjectConfig(
            templateId = base.templateId,
            deviceId = base.deviceId,
            clockId = clockCombo.selectedItem as? ClockId ?: base.clockId,
            probeId = probeCombo.selectedItem as? ProbeId ?: base.probeId,
        )
        dirty = current != base
        applyButton.isEnabled = dirty && !snapshot.runtime.busy
        resetButton.isEnabled = dirty
        diffButton.isEnabled = true
        updatePresetLabelSafe()
    }

    private fun updatePresetLabelSafe() {
        val supported = snapshot.detection as? ProjectDetector.Detection.Supported ?: return
        updatePresetLabel(supported)
    }

    private fun reloadFromSaved() {
        val supported = snapshot.detection as? ProjectDetector.Detection.Supported ?: return
        val config = supported.config
        loading = true
        clockCombo.selectedItem = config.clockId
        probeCombo.selectedItem = config.probeId
        loading = false
        saved = config
        expectedStamps = transaction.stamp(supported.projectRoot)
        dirty = false
        applyButton.isEnabled = false
        resetButton.isEnabled = false
        stateLabel.text = "已重置为磁盘上的配置"
        updateClockNote()
    }

    private fun draftConfig(): ProjectConfig? {
        val base = saved ?: return null
        return ProjectConfig(
            templateId = base.templateId,
            deviceId = base.deviceId,
            clockId = clockCombo.selectedItem as? ClockId ?: base.clockId,
            probeId = probeCombo.selectedItem as? ProbeId ?: base.probeId,
        )
    }

    private fun applyDraft(): Boolean {
        val supported = snapshot.detection as? ProjectDetector.Detection.Supported ?: return false
        if (snapshot.runtime.busy) {
            Messages.showInfoMessage(project, "已有任务正在运行，配置不会被应用。请等待完成或先停止。", "工程配置")
            return false
        }
        val draft = draftConfig() ?: return false
        val stamps = expectedStamps ?: transaction.stamp(supported.projectRoot)
        return when (val result = transaction.apply(supported.projectRoot, draft, snapshot.tools, stamps.first, stamps.second)) {
            is ProjectConfigurationTransaction.Result.Success -> {
                saved = draft
                dirty = false
                applyButton.isEnabled = false
                resetButton.isEnabled = false
                expectedStamps = transaction.stamp(supported.projectRoot)
                service.refresh()
                service.markNeedsReconfigure()
                stateLabel.text = "已应用；请重新配置 CMake"
                true
            }

            is ProjectConfigurationTransaction.Result.Conflict -> {
                Messages.showWarningDialog(project, result.message, "配置冲突")
                expectedStamps = transaction.stamp(supported.projectRoot)
                false
            }

            is ProjectConfigurationTransaction.Result.Failed -> {
                Messages.showErrorDialog(project, result.message, "应用工程配置失败")
                false
            }
            else -> {
                Messages.showErrorDialog(project, "未知的配置事务结果", "应用工程配置失败")
                false
            }
        }
    }

    private fun showDiff() {
        val base = saved ?: return
        val draft = draftConfig() ?: return
        val text = buildString {
            appendLine("当前（磁盘）配置：")
            appendLine("  时钟：${base.clockId.displayName}")
            appendLine("  探针：${base.probeId.displayName}")
            appendLine()
            appendLine("应用后将写入：")
            appendLine("  时钟：${draft.clockId.displayName}")
            appendLine("  探针：${draft.probeId.displayName}")
            appendLine()
            appendLine("文件：")
            appendLine("  .gd32/project.json")
            appendLine("  CMakeUserPresets.json（只替换插件受管预设，保留其他条目）")
            if (draft.clockId.requiresExternalCrystal) {
                appendLine()
                appendLine("注意：外部 HXTAL 8 MHz 需要板上确有该晶振。")
            }
        }
        TextDialog(project, "工程配置差异", text).show()
    }

    override fun isDirty(): Boolean = dirty

    override fun apply(): Boolean = applyDraft()

    override fun dispose() {
        service.unregisterDraftGuard(this)
    }

    private fun wrappingText(text: String): javax.swing.JTextArea = javax.swing.JTextArea(text).apply {
        isEditable = false
        isOpaque = false
        lineWrap = true
        wrapStyleWord = true
        font = JBLabel().font
        foreground = com.intellij.util.ui.UIUtil.getLabelForeground()
        border = JBUI.Borders.empty()
        maximumSize = java.awt.Dimension(Int.MAX_VALUE, preferredSize.height)
    }

    private fun renderer(text: (Any?) -> String?) = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean,
        ): java.awt.Component = super.getListCellRendererComponent(list, text(value), index, isSelected, cellHasFocus)
    }
}
