package io.github.gd32assistant.wizard

import com.intellij.ide.util.projectWizard.SettingsStep
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.platform.ProjectGeneratorPeer
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.DeviceDefinition
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.domain.ProbeId
import io.github.gd32assistant.ide.Gd32SettingsConfigurable
import io.github.gd32assistant.tools.ToolchainSettings
import java.awt.Component
import java.awt.Dimension
import javax.swing.DefaultListCellRenderer
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel

/**
 * The GD32 form embedded in the native CLion "New Project" wizard. It only collects an immutable
 * [ProjectConfig]; the actual generation is done once by [CreateGd32ProjectUseCase] after the IDE
 * creates and opens the project directory.
 */
class Gd32WizardPeer(
    private val devices: DeviceRepository = DeviceRepository.fromResources(),
) : ProjectGeneratorPeer<ProjectConfig> {

    private val device: DeviceDefinition get() = chipCombo.selectedItem as DeviceDefinition
    private val chipCombo = JComboBox(devices.all().toTypedArray()).apply {
        selectedItem = devices.require("gd32f303cct6")
        renderer = labelledRenderer { (it as? DeviceDefinition)?.let { d -> "${d.displayName} · ${d.packageName}" } }
    }
    private val clockCombo = JComboBox(ClockId.entries.toTypedArray()).apply {
        selectedItem = device.defaultClock
        renderer = labelledRenderer { (it as? ClockId)?.displayName }
        addActionListener { updateNotes() }
        preferredSize = Dimension(JBUI.scale(240), preferredSize.height)
    }
    private val probeCombo = JComboBox(ProbeId.entries.toTypedArray()).apply {
        selectedItem = device.defaultProbe
        renderer = labelledRenderer { (it as? ProbeId)?.displayName }
        preferredSize = Dimension(JBUI.scale(240), preferredSize.height)
    }
    private val chipLabel = JBLabel("${device.displayName} · ${device.summary}")
    private val clockNote = JBLabel(" ")
    private val toolLabel = JBLabel(" ")
    private val swdLabel = JBLabel("SWD 时钟 ${device.openocd.adapterSpeedKHz} kHz（模板默认，暂不可改）")
    private val settingsButton = JButton("工具设置…").apply {
        addActionListener {
            ShowSettingsUtil.getInstance().showSettingsDialog(null, Gd32SettingsConfigurable::class.java)
            refreshTools()
        }
    }
    private val hint = JBTextArea(
        "创建后工程以 CMake 打开；PC13 LED 为示例，请按实际板子修改。工具未配置也能创建，相关操作在配置前不可用。",
    ).apply {
        lineWrap = true
        wrapStyleWord = true
        isEditable = false
        isOpaque = false
        border = JBUI.Borders.emptyTop(4)
        font = chipLabel.font
        foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
    }

    private val panel: JPanel = FormBuilder.createFormBuilder()
        .addLabeledComponent(JBLabel("芯片型号："), chipCombo)
        .addComponent(chipLabel)
        .addComponent(JBLabel("模板 ${device.templateId} · C11 · CMake + Ninja"))
        .addLabeledComponent(JBLabel("时钟模式："), clockCombo)
        .addComponent(clockNote)
        .addLabeledComponent(JBLabel("调试探针："), probeCombo)
        .addComponent(swdLabel)
        .addLabeledComponent(JBLabel("工具环境："), toolLabel)
        .addComponent(settingsButton)
        .addComponent(hint)
        .panel.apply {
            border = JBUI.Borders.emptyTop(8)
            updateNotes()
            refreshTools()
        }

    init {
        chipCombo.addActionListener {
            chipLabel.text = "${device.displayName} · ${device.summary}"
            swdLabel.text = "SWD 时钟 ${device.openocd.adapterSpeedKHz} kHz（模板默认，暂不可改）"
            clockCombo.model = javax.swing.DefaultComboBoxModel(device.supportedClocks.toTypedArray())
            clockCombo.selectedItem = device.defaultClock
            probeCombo.model = javax.swing.DefaultComboBoxModel(device.supportedProbes.toTypedArray())
            probeCombo.selectedItem = device.defaultProbe
            updateNotes()
        }
    }

    fun component(): JComponent = panel

    override fun getComponent(): JComponent = panel

    override fun getComponent(myLocationField: TextFieldWithBrowseButton, checkValid: Runnable): JComponent = panel

    override fun buildUI(settingsStep: SettingsStep) {
        // The CLion project settings step asks for getComponent(), not a list of fields.
    }

    override fun getSettings(): ProjectConfig = ProjectConfig(
        templateId = device.templateId,
        deviceId = device.id,
        clockId = clockCombo.selectedItem as? ClockId ?: device.defaultClock,
        probeId = probeCombo.selectedItem as? ProbeId ?: device.defaultProbe,
    )

    override fun validate(): ValidationInfo? {
        val issues = CreateGd32ProjectUseCase.validate(getSettings())
        if (issues.isEmpty()) return null
        return ValidationInfo(issues.joinToString("\n"), panel)
    }

    override fun isBackgroundJobRunning(): Boolean = false

    private fun updateNotes() {
        val clock = clockCombo.selectedItem as? ClockId
        clockNote.text = when {
            clock == null -> " "
            clock.requiresExternalCrystal -> "⚠ 须确认板上晶振为 8 MHz，否则系统时钟不正确"
            else -> clock.note
        }
    }

    private fun refreshTools() {
        val snapshot = ToolchainSettings.getInstance().snapshot()
        val missing = buildList {
            if (!snapshot.hasCmake) add("CMake")
            if (!snapshot.hasNinja) add("Ninja")
            if (!snapshot.hasPython) add("Python 3")
            if (!snapshot.hasArmGcc) add("Arm GCC")
            if (!snapshot.hasOpenOcd) add("OpenOCD")
        }
        toolLabel.text = when {
            missing.isEmpty() -> "已配置"
            missing.size == 5 -> "未配置（仍可创建工程）"
            else -> "缺少：${missing.joinToString("、")}（仍可创建工程）"
        }
    }

    private fun labelledRenderer(text: (Any?) -> String?) = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean,
        ): Component = super.getListCellRendererComponent(list, text(value), index, isSelected, cellHasFocus)
    }
}
