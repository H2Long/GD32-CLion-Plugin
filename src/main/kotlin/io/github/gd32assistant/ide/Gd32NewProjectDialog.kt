package io.github.gd32assistant.ide

import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.FormBuilder
import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.DeviceDefinition
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.PathPolicy
import io.github.gd32assistant.domain.ProbeId
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.template.ProjectGenerator
import io.github.gd32assistant.tools.ToolchainSettings
import java.awt.BorderLayout
import java.io.File
import javax.swing.DefaultListCellRenderer
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * New-project form. It only collects values; generation happens after the dialog closes so the
 * dialog never blocks while 81 template files are written.
 */
class Gd32NewProjectDialog(private val project: Project?) : DialogWrapper(project) {

    private val devices = DeviceRepository.fromResources()
    private val device: DeviceDefinition get() = chipCombo.selectedItem as DeviceDefinition
    private val nameField = JTextField("gd32-blink")
    private val parentField = PathInputField(chooseDirectory = true, project = project)
    private val chipCombo = JComboBox(devices.all().toTypedArray()).apply {
        selectedItem = devices.require("gd32f303cct6")
        renderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean,
            ): java.awt.Component {
                val device = value as? DeviceDefinition
                return super.getListCellRendererComponent(
                    list,
                    device?.let { "${it.displayName} · ${it.packageName}" },
                    index,
                    isSelected,
                    cellHasFocus,
                )
            }
        }
        isEnabled = true
    }
    private val clockCombo = JComboBox(ClockId.entries.toTypedArray()).apply {
        selectedItem = device.defaultClock
        renderer = clockRenderer()
    }
    private val probeCombo = JComboBox(ProbeId.entries.toTypedArray()).apply {
        selectedItem = device.defaultProbe
        renderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean,
            ): java.awt.Component {
                val probe = value as? ProbeId
                return super.getListCellRendererComponent(list, probe?.displayName, index, isSelected, cellHasFocus)
            }
        }
    }
    private val targetLabel = JBLabel(" ")
    private val chipInfo = JBLabel(" ")
    private val clockNote = JBLabel(" ")
    private val toolsLabel = JBLabel(" ")
    private val settingsLink = javax.swing.JButton("打开工具设置").apply {
        addActionListener { ShowSettingsUtil.getInstance().showSettingsDialog(project, Gd32SettingsConfigurable::class.java) }
    }

    init {
        title = "新建 GD32 工程"
        parentField.text = project?.basePath ?: System.getProperty("user.home")
        init()
        val previewListener = object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = updatePreview()
            override fun removeUpdate(e: DocumentEvent) = updatePreview()
            override fun changedUpdate(e: DocumentEvent) = updatePreview()
        }
        nameField.document.addDocumentListener(previewListener)
        parentField.textField.document.addDocumentListener(previewListener)
        chipCombo.addActionListener {
            clockCombo.model = javax.swing.DefaultComboBoxModel(device.supportedClocks.toTypedArray())
            clockCombo.selectedItem = device.defaultClock
            probeCombo.model = javax.swing.DefaultComboBoxModel(device.supportedProbes.toTypedArray())
            probeCombo.selectedItem = device.defaultProbe
            updatePreview()
        }
        clockCombo.addActionListener { updatePreview() }
        updatePreview()
    }

    override fun createCenterPanel(): JComponent {
        val form = FormBuilder.createFormBuilder()
            .addLabeledComponent(JBLabel("工程名："), nameField)
            .addLabeledComponent(JBLabel("目标父目录："), parentField)
            .addComponent(targetLabel)
            .addLabeledComponent(JBLabel("芯片型号："), chipCombo)
            .addComponent(chipInfo)
            .addLabeledComponent(JBLabel("时钟："), clockCombo)
            .addComponent(clockNote)
            .addLabeledComponent(JBLabel("调试探针："), probeCombo)
            .addLabeledComponent(JBLabel("工具状态："), toolsLabel)
            .addComponent(settingsLink)
        val panel = JPanel(BorderLayout())
        panel.add(form.panel, BorderLayout.CENTER)
        return panel
    }

    override fun doValidate(): ValidationInfo? {
        val issues = validationIssues()
        if (issues.isEmpty()) return null
        return ValidationInfo(issues.joinToString("\n") { it.toString() }, nameField)
    }

    private fun validationIssues(): List<io.github.gd32assistant.domain.ValidationIssue> {
        val name = nameField.text.trim()
        val parent = parentField.text.trim()
        val issues = PathPolicy.validateProjectName(name).toMutableList()
        if (parent.isEmpty()) {
            issues += io.github.gd32assistant.domain.ValidationIssue("目标父目录", "请选择目标父目录")
        } else {
            try {
                val parentPath = File(parent).toPath()
                issues += PathPolicy.validateTargetDirectory(parentPath.resolve(name))
            } catch (_: java.nio.file.InvalidPathException) {
                issues += io.github.gd32assistant.domain.ValidationIssue("目标父目录", "目录包含无效字符")
            }
        }
        return issues
    }

    private fun updatePreview() {
        val parent = parentField.text.trim()
        val name = nameField.text.trim()
        targetLabel.text = if (parent.isEmpty()) {
            "目标目录：<未选择>"
        } else {
            try {
                "将创建：${File(parent).toPath().resolve(name)}"
            } catch (_: java.nio.file.InvalidPathException) {
                "目标目录包含无效字符"
            }
        }
        chipInfo.text = "${device.summary} · ${device.packageName}"
        val clock = clockCombo.selectedItem as? ClockId
        clockNote.text = when {
            clock == null -> " "
            clock.requiresExternalCrystal -> "⚠ 须确认板上晶振为 8 MHz，否则系统时钟不正确"
            else -> clock.note
        }
        val snapshot = ToolchainSettings.getInstance().snapshot()
        val missing = buildList {
            if (!snapshot.hasCmake) add("CMake")
            if (!snapshot.hasNinja) add("Ninja")
            if (!snapshot.hasPython) add("Python 3")
            if (!snapshot.hasArmGcc) add("Arm GCC")
            if (!snapshot.hasOpenOcd) add("OpenOCD")
        }
        toolsLabel.text = if (missing.isEmpty()) {
            "工具已配置（可离线创建工程）"
        } else {
            "未配置：${missing.joinToString("、")}。仍可创建工程，相关操作在配置前不可用。"
        }
    }

    private fun clockRenderer() = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean,
        ): java.awt.Component {
            val clock = value as? ClockId
            val text = clock?.let { "${it.displayName}（${it.id}）" }
            return super.getListCellRendererComponent(list, text, index, isSelected, cellHasFocus)
        }
    }

    /** Shows the dialog and returns the generation request, or null when cancelled. */
    fun showRequest(): ProjectGenerator.Request? {
        if (!showAndGet()) return null
        val parent = File(parentField.text.trim()).toPath()
        return ProjectGenerator.Request(
            projectName = nameField.text.trim(),
            parentDirectory = parent,
            config = ProjectConfig(
                templateId = device.templateId,
                deviceId = device.id,
                clockId = clockCombo.selectedItem as ClockId,
                probeId = probeCombo.selectedItem as ProbeId,
            ),
            tools = ToolchainSettings.getInstance().snapshot(),
        )
    }
}
