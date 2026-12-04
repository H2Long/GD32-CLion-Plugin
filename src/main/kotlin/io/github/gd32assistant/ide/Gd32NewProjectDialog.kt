package io.github.gd32assistant.ide

import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.PathPolicy
import io.github.gd32assistant.template.ProjectGenerator
import io.github.gd32assistant.tools.ToolchainSettings
import io.github.gd32assistant.wizard.*
import java.awt.BorderLayout
import java.awt.Dimension
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTextField

class Gd32NewProjectDialog(private val project: Project?) : DialogWrapper(project) {
    private val nameField = JTextField("gd32-blink")
    private val parentField = PathInputField(chooseDirectory = true, project = project)
    private val options = ProjectOptionsPanel(DeviceRepository.fromResources(), RecentDeviceSettings.getInstance().ids(),
        { ToolchainSettings.getInstance().snapshot() },
        { ShowSettingsUtil.getInstance().showSettingsDialog(project, Gd32SettingsConfigurable::class.java) })

    init {
        title = "新建 GD32 工程"
        setOKButtonText("创建工程")
        parentField.text = project?.basePath ?: System.getProperty("user.home")
        init()
        val listener = ProjectOptionsPanel.changeListener { updateTarget() }
        nameField.document.addDocumentListener(listener)
        parentField.textField.document.addDocumentListener(listener)
        options.onChanged = { isOKActionEnabled = options.config() != null }
        updateTarget()
    }

    override fun getPreferredFocusedComponent(): JComponent = nameField
    override fun createCenterPanel(): JComponent {
        val location = FormBuilder.createFormBuilder()
            .addComponent(TitledSeparator("工程位置"))
            .addLabeledComponent("工程名：", nameField)
            .addLabeledComponent("目标父目录：", parentField)
            .panel
        val content = JPanel(BorderLayout(0, JBUI.scale(12))).apply {
            border = JBUI.Borders.empty(8)
            add(location, BorderLayout.NORTH)
            add(options, BorderLayout.CENTER)
        }
        return JBScrollPane(content).apply {
            border = JBUI.Borders.empty()
            preferredSize = Dimension(JBUI.scale(580), JBUI.scale(660))
            horizontalScrollBarPolicy = javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            verticalScrollBar.unitIncrement = JBUI.scale(16)
        }
    }

    private fun updateTarget() { options.setTarget(ProjectWizardModel.target(parentField.text, nameField.text)) }

    override fun doValidate(): ValidationInfo? {
        if (options.config() == null) return ValidationInfo("没有匹配芯片，请修改搜索条件", options.searchField)
        val issues = PathPolicy.validateProjectName(nameField.text.trim()).toMutableList()
        if (parentField.text.isBlank()) return ValidationInfo("请选择目标父目录", parentField.textField)
        try {
            issues += PathPolicy.validateTargetDirectory(Path.of(parentField.text).resolve(nameField.text.trim()))
        } catch (_: java.nio.file.InvalidPathException) {
            return ValidationInfo("目录包含无效字符", parentField.textField)
        }
        return if (issues.isEmpty()) null else ValidationInfo(issues.joinToString("\n"), nameField)
    }

    fun showRequest(): ProjectGenerator.Request? {
        if (!showAndGet()) return null
        return ProjectGenerator.Request(nameField.text.trim(), Path.of(parentField.text),
            options.config() ?: return null, ToolchainSettings.getInstance().snapshot())
    }
}
