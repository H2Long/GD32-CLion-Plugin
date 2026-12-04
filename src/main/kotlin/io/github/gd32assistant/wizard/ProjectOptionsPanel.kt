package io.github.gd32assistant.wizard

import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.gd32assistant.domain.*
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.awt.BorderLayout
import java.awt.Component
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/** Native Swing controls and IDE theme colors, matching the host wizard rather than a custom skin. */
class ProjectOptionsPanel(
    private val devices: DeviceRepository,
    recentIds: List<String>,
    private val toolSnapshot: () -> ToolchainSnapshot,
    private val openSettings: () -> Unit,
) : JPanel(BorderLayout()) {
    val searchField = JTextField().apply { toolTipText = "搜索型号、封装或容量，例如 F303RE、LQFP64、512"; name = "chipSearch" }
    val chipCombo = JComboBox(devices.all().toTypedArray()).apply {
        name = "chipSelection"
        preferredSize = java.awt.Dimension(JBUI.scale(300), preferredSize.height)
        selectedItem = devices.require("gd32f303cct6")
        renderer = renderer { (it as? DeviceDefinition)?.displayName }
    }
    val recentCombo = JComboBox((listOf(if (ProjectWizardModel.recent(recentIds, devices).isEmpty()) "暂无最近使用记录" else "选择最近创建的型号…") + ProjectWizardModel.recent(recentIds, devices)).toTypedArray()).apply {
        name = "recentDevices"
        preferredSize = java.awt.Dimension(JBUI.scale(300), preferredSize.height)
        isEnabled = itemCount > 1
        renderer = renderer { value -> devices.get(value?.toString().orEmpty())?.displayName ?: value?.toString() }
    }
    private var selected = devices.require("gd32f303cct6")
    val clockCombo = JComboBox(selected.supportedClocks.toTypedArray()).apply {
        renderer = renderer { (it as? ClockId)?.displayName }
        preferredSize = java.awt.Dimension(JBUI.scale(300), preferredSize.height)
    }
    val probeCombo = JComboBox(selected.supportedProbes.toTypedArray()).apply {
        renderer = renderer { (it as? ProbeId)?.displayName }
        preferredSize = java.awt.Dimension(JBUI.scale(300), preferredSize.height)
    }
    val advancedToggle = JCheckBox("高级参数").apply { name = "advancedToggle" }
    private val flash = JBLabel()
    private val ram = JBLabel()
    private val packageLabel = JBLabel()
    private val count = JBLabel()
    private val clockNote = note()
    private val advancedInfo = note()
    val advancedPanel = JPanel(BorderLayout()).apply { isVisible = false; name = "advancedParameters" }
    val summaryArea = note().apply { name = "creationSummary" }
    val toolStatus = note().apply { name = "toolStatus" }
    val settingsButton = JButton("配置工具…").apply { name = "configureTools" }
    private var target = "使用上方 CLion 工程位置"
    private var adjusting = false
    var onChanged: () -> Unit = {}

    init {
        val facts = JPanel(java.awt.GridLayout(1, 3, JBUI.scale(16), 0)).apply {
            add(flash); add(ram); add(packageLabel)
            border = JBUI.Borders.empty(4, 0, 8, 0)
        }
        advancedPanel.add(advancedInfo)
        val form = FormBuilder.createFormBuilder()
            .addComponent(TitledSeparator("芯片"))
            .addLabeledComponent("搜索型号：", searchField)
            .addLabeledComponent("最近使用：", recentCombo)
            .addLabeledComponent("芯片型号：", chipCombo)
            .addComponent(count)
            .addComponent(facts)
            .addComponent(TitledSeparator("时钟与探针"))
            .addLabeledComponent("时钟模式：", clockCombo)
            .addComponent(clockNote)
            .addLabeledComponent("调试探针：", probeCombo)
            .addComponent(advancedToggle)
            .addComponent(advancedPanel)
            .addComponent(TitledSeparator("创建摘要"))
            .addComponent(summaryArea)
            .addComponent(toolStatus)
            .addComponent(settingsButton)
            .addComponent(note("工程使用 CMake + Ninja。PC13 为 LED 示例引脚，请按板卡修改。"))
            .panel
        add(form, BorderLayout.NORTH)
        searchField.document.addDocumentListener(changeListener { filter() })
        chipCombo.addActionListener {
            if (!adjusting) {
                val device = chipCombo.selectedItem as? DeviceDefinition
                if (device != null && device.id != selected.id) {
                    selected = device
                    adjusting = true
                    clockCombo.model = DefaultComboBoxModel(device.supportedClocks.toTypedArray())
                    clockCombo.selectedItem = device.defaultClock
                    probeCombo.model = DefaultComboBoxModel(device.supportedProbes.toTypedArray())
                    probeCombo.selectedItem = device.defaultProbe
                    adjusting = false
                }
                refresh()
            }
        }
        recentCombo.addActionListener {
            val id = recentCombo.selectedItem as? String
            if (id != null && devices.get(id) != null) {
                searchField.text = ""
                chipCombo.selectedItem = devices.require(id)
                recentCombo.selectedIndex = 0
            }
        }
        clockCombo.addActionListener { if (!adjusting) refresh() }
        probeCombo.addActionListener { if (!adjusting) refresh() }
        advancedToggle.addActionListener {
            advancedPanel.isVisible = advancedToggle.isSelected
            revalidate(); repaint()
        }
        settingsButton.addActionListener { openSettings(); refresh() }
        refresh()
    }

    fun config(): ProjectConfig? {
        val device = chipCombo.selectedItem as? DeviceDefinition ?: return null
        return ProjectConfig(templateId = device.templateId, deviceId = device.id,
            clockId = clockCombo.selectedItem as ClockId, probeId = probeCombo.selectedItem as ProbeId)
    }

    fun setTarget(path: String) { if (target != path) { target = path; refresh() } }

    private fun filter() {
        val matches = ProjectWizardModel.search(devices.all(), searchField.text)
        val previous = selected
        adjusting = true
        chipCombo.model = DefaultComboBoxModel(matches.toTypedArray())
        chipCombo.selectedItem = matches.firstOrNull { it.id == previous.id } ?: matches.firstOrNull()
        adjusting = false
        // Use the same transition as a manual selection, including device-specific defaults.
        val choice = chipCombo.selectedItem as? DeviceDefinition
        if (choice != null && choice.id != selected.id) {
            selected = choice
            adjusting = true
            clockCombo.model = DefaultComboBoxModel(choice.supportedClocks.toTypedArray())
            clockCombo.selectedItem = choice.defaultClock
            probeCombo.model = DefaultComboBoxModel(choice.supportedProbes.toTypedArray())
            probeCombo.selectedItem = choice.defaultProbe
            adjusting = false
        }
        refresh()
    }

    fun refresh() {
        val config = config()
        val device = config?.let { devices.require(it.deviceId) }
        count.text = if (device == null) "没有匹配型号，请修改搜索条件" else "${chipCombo.itemCount} 个匹配型号"
        flash.text = "Flash  ${device?.let { "${it.flashBytes / 1024} KiB" } ?: "—"}"
        ram.text = "RAM  ${device?.let { "${it.ramBytes / 1024} KiB" } ?: "—"}"
        packageLabel.text = "封装  ${device?.packageName ?: "—"}"
        clockCombo.isEnabled = device != null; probeCombo.isEnabled = device != null
        advancedInfo.text = device?.let { "内核：${it.core} · FPU：${it.fpu}\nSWD：${it.openocd.adapterSpeedKHz} kHz · 栈预留：${it.stackBytes / 1024} KiB（模板默认）\n上述参数只读；本页仅选择已适配的芯片与时钟。" }.orEmpty()
        clockNote.text = config?.clockId?.let {
            if (it.requiresExternalCrystal) "需要板载 8 MHz 外部晶振，请核对实际硬件。" else it.note
        }.orEmpty()
        summaryArea.text = if (config == null) "请选择支持的芯片型号" else ProjectWizardModel.summary(config, target, devices)
        val missing = ProjectWizardModel.missingTools(toolSnapshot())
        toolStatus.text = if (missing.isEmpty()) "工具路径已配置；可创建工程，构建前请运行环境检查。"
            else "尚未配置：${missing.joinToString("、")}。\n可先创建工程；构建/烧录前请配置对应工具。"
        settingsButton.text = if (missing.isEmpty()) "工具设置…" else "配置缺失工具…"
        onChanged()
    }

    companion object {
        fun note(text: String = "") = JBTextArea(text).apply {
            isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
            font = UIUtil.getLabelFont(); foreground = UIUtil.getContextHelpForeground()
            border = JBUI.Borders.empty(2, 0, 4, 0)
        }
        fun changeListener(changed: () -> Unit) = object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = changed()
            override fun removeUpdate(e: DocumentEvent) = changed()
            override fun changedUpdate(e: DocumentEvent) = changed()
        }
        private fun renderer(text: (Any?) -> String?) = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(list: JList<*>?, value: Any?, index: Int,
                isSelected: Boolean, cellHasFocus: Boolean): Component =
                super.getListCellRendererComponent(list, text(value), index, isSelected, cellHasFocus)
        }
    }
}
