package io.github.gd32assistant.wizard

import com.intellij.ide.util.projectWizard.SettingsStep
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.platform.ProjectGeneratorPeer
import com.intellij.ui.TitledSeparator
import com.intellij.util.ui.JBUI
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.ide.Gd32SettingsConfigurable
import io.github.gd32assistant.tools.ToolchainSettings
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel

/** CLion owns the location field; all other options are shared with the Tools dialog. */
class Gd32WizardPeer(private val devices: DeviceRepository = DeviceRepository.fromResources()) : ProjectGeneratorPeer<ProjectConfig> {
    private val options = ProjectOptionsPanel(devices, RecentDeviceSettings.getInstance().ids(),
        { ToolchainSettings.getInstance().snapshot() },
        { ShowSettingsUtil.getInstance().showSettingsDialog(null, Gd32SettingsConfigurable::class.java) })
    private val locationHint = ProjectOptionsPanel.note("使用上方 CLion 的工程位置；最终目录会同步到创建摘要。")
    private val panel = JPanel(BorderLayout(0, JBUI.scale(8))).apply {
        border = JBUI.Borders.emptyTop(8)
        add(JPanel(BorderLayout()).apply {
            add(TitledSeparator("工程位置"), BorderLayout.NORTH)
            add(locationHint, BorderLayout.CENTER)
        }, BorderLayout.NORTH)
        add(options, BorderLayout.CENTER)
    }
    private val scroll = com.intellij.ui.components.JBScrollPane(panel).apply {
        border = JBUI.Borders.empty()
        preferredSize = java.awt.Dimension(JBUI.scale(520), JBUI.scale(600))
        horizontalScrollBarPolicy = javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        verticalScrollBar.unitIncrement = JBUI.scale(16)
    }
    private var locationField: TextFieldWithBrowseButton? = null
    private var locationListener: javax.swing.event.DocumentListener? = null
    private var checkValid: Runnable? = null

    init { options.onChanged = { checkValid?.run() } }
    fun component(): JComponent = scroll
    fun updateLocation(path: String) { options.setTarget(path.ifBlank { "请选择 CLion 工程位置" }) }
    override fun getComponent(): JComponent = scroll
    override fun getComponent(myLocationField: TextFieldWithBrowseButton, checkValid: Runnable): JComponent {
        if (locationField !== myLocationField) {
            locationListener?.let { locationField?.textField?.document?.removeDocumentListener(it) }
            locationField = myLocationField
            val listener = ProjectOptionsPanel.changeListener { updateLocation(myLocationField.text) }
            locationListener = listener
            myLocationField.textField.document.addDocumentListener(listener)
        }
        this.checkValid = checkValid
        updateLocation(myLocationField.text)
        return scroll
    }
    override fun buildUI(settingsStep: SettingsStep) = Unit
    override fun getSettings(): ProjectConfig = options.config()
        ?: ProjectConfig(templateId = "", deviceId = "", clockId = io.github.gd32assistant.domain.ClockId.IRC8M,
            probeId = io.github.gd32assistant.domain.ProbeId.STLINK) // Invalid sentinel: host may read settings before validate().
    override fun validate(): ValidationInfo? {
        val config = options.config() ?: return ValidationInfo("没有匹配芯片，请修改搜索条件", options.searchField)
        val issues = CreateGd32ProjectUseCase.validate(config, devices)
        return if (issues.isEmpty()) null else ValidationInfo(issues.joinToString("\n"), panel)
    }
    override fun isBackgroundJobRunning(): Boolean = false
}
