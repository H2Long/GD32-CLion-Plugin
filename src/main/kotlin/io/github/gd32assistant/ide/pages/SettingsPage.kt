package io.github.gd32assistant.ide.pages

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.execution.DefaultProcessRunner
import io.github.gd32assistant.ide.Gd32SettingsConfigurable
import io.github.gd32assistant.ide.Gd32Ui
import io.github.gd32assistant.ide.TextDialog
import io.github.gd32assistant.serial.SerialPorts
import io.github.gd32assistant.state.DraftGuard
import io.github.gd32assistant.state.Gd32ProjectService
import io.github.gd32assistant.state.ProjectSnapshot
import io.github.gd32assistant.tools.EnvironmentReportRenderer
import io.github.gd32assistant.tools.ToolDetector
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * Local, machine-only settings: build type, serial monitor parameters and the shared toolchain
 * summary. Tool paths themselves live in Settings → Tools → GD32 Assistant and are not duplicated
 * here. Changes are draft-only until Apply; switching tabs never writes files.
 */
class SettingsPage(
    private val project: Project,
    private val service: Gd32ProjectService,
) : JPanel(BorderLayout()), Disposable, DraftGuard {

    override val label: String = "本机设置"

    private val profileCombo = JComboBox(Profile.entries.toTypedArray()).apply { renderer = Gd32Ui.profileRenderer() }
    private val portCombo = JComboBox<String>(SerialPorts.list().toTypedArray()).apply {
        isEditable = true
        maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
    }
    private val refreshPorts = JButton(AllIcons.Actions.Refresh)
    private val baudCombo = JComboBox(arrayOf(9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600)).apply {
        isEditable = true
    }
    private val dataBits = JComboBox(arrayOf("8"))
    private val parity = JComboBox(arrayOf("None"))
    private val stopBits = JComboBox(arrayOf("1"))
    private val encoding = JComboBox(arrayOf("UTF-8"))
    private val display = JComboBox(arrayOf("文本", "HEX"))
    private val timestamps = JCheckBox("显示时间戳")
    private val toolsLabel = Gd32Ui.mutedLabel(" ")
    private val checkStatus = Gd32Ui.mutedLabel("尚未检查")
    private val applyButton = JButton("应用")
    private val resetButton = JButton("重置")
    private val checkButton = JButton("检查当前配置")

    private var snapshot: ProjectSnapshot = service.snapshot()
    private var initial = Stored()
    private var loading = true
    private var dirty = false

    private data class Stored(
        val profile: Profile = Profile.DEBUG,
        val port: String = "",
        val baud: Int = 115200,
        val hex: Boolean = false,
        val timestamps: Boolean = false,
        val encoding: String = "UTF-8",
    )

    init {
        border = JBUI.Borders.empty(10)
        initial = readStored()
        load(initial)
        add(JBScrollPane(createContent()).apply {
            border = JBUI.Borders.empty()
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
        }, BorderLayout.CENTER)
        add(createButtons(), BorderLayout.SOUTH)

        installDirtyTracking()
        refreshPorts.addActionListener { reloadPorts() }
        applyButton.addActionListener { applyDraft() }
        resetButton.addActionListener { reset() }
        checkButton.addActionListener { checkCurrentTools() }
        loading = false
        service.registerDraftGuard(this)
        service.addListener(this) { onSnapshot(it) }
    }

    private fun createContent(): JComponent {
        val form = FormBuilder.createFormBuilder()
            .addComponent(Gd32Ui.sectionTitle("运行上下文（仅本机）"))
            .addLabeledComponent(JBLabel("构建类型："), profileCombo)
            .addLabeledComponent(JBLabel("监视串口："), JPanel(BorderLayout()).apply {
                add(portCombo, BorderLayout.CENTER)
                add(refreshPorts, BorderLayout.EAST)
            })
            .addLabeledComponent(JBLabel("波特率："), baudCombo)
            .addLabeledComponent(JBLabel("数据位 / 校验 / 停止位："), JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
                add(dataBits)
                add(parity)
                add(stopBits)
            })
            .addLabeledComponent(JBLabel("文本编码："), encoding)
            .addLabeledComponent(JBLabel("接收显示："), display)
            .addComponent(timestamps)
            .addComponent(wrappingText("串口参数只影响监视器，不影响 OpenOCD/SWD。波特率与烧录速度是两回事。"))

            .addSeparator()
            .addComponent(Gd32Ui.sectionTitle("工具环境（全局）"))
            .addLabeledComponent(JBLabel("工具摘要："), toolsLabel)
            .addLabeledComponent(JBLabel("检查状态："), checkStatus)
            .addComponent(JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
                add(checkButton)
                add(JButton("打开全局工具设置…").apply {
                    addActionListener {
                        ShowSettingsUtil.getInstance().showSettingsDialog(project, Gd32SettingsConfigurable::class.java)
                        service.refresh()
                        refreshTools(snapshot)
                    }
                })
            })
            .addComponent(wrappingText("工具路径不在这里重复维护；检查只读取当前配置，不保存、不安装、不连接探针。"))
            .panel
        return JPanel(BorderLayout()).apply { add(form, BorderLayout.NORTH) }
    }

    private fun createButtons(): JComponent = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.emptyTop(6)
        add(JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
            add(resetButton)
            add(applyButton)
        }, BorderLayout.EAST)
    }

    private fun installDirtyTracking() {
        profileCombo.addActionListener { markDirty() }
        portCombo.addActionListener { markDirty() }
        (portCombo.editor.editorComponent as? javax.swing.JTextField)?.document?.addDocumentListener(simpleListener())
        baudCombo.addActionListener { markDirty() }
        (baudCombo.editor.editorComponent as? javax.swing.JTextField)?.document?.addDocumentListener(simpleListener())
        encoding.addActionListener { markDirty() }
        display.addActionListener { markDirty() }
        timestamps.addActionListener { markDirty() }
    }

    private fun wrappingText(text: String): javax.swing.JTextArea = javax.swing.JTextArea(text).apply {
        isEditable = false
        isOpaque = false
        lineWrap = true
        wrapStyleWord = true
        font = JBLabel().font
        foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
        border = JBUI.Borders.empty()
        maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
    }

    private fun simpleListener() = object : DocumentListener {
        override fun insertUpdate(e: DocumentEvent) = markDirty()
        override fun removeUpdate(e: DocumentEvent) = markDirty()
        override fun changedUpdate(e: DocumentEvent) = markDirty()
    }

    private fun markDirty() {
        if (loading) return
        dirty = readDraft() != initial
        applyButton.isEnabled = dirty
        resetButton.isEnabled = dirty
    }

    private fun readStored(): Stored {
        val state = service.snapshot()
        return Stored(
            profile = state.profile,
            port = service.getLocalSerialPort(),
            baud = service.getLocalBaud(),
            hex = service.getLocalHexDisplay(),
            timestamps = service.getLocalTimestamps(),
            encoding = service.getLocalEncoding(),
        )
    }

    private fun readDraft(): Stored = Stored(
        profile = profileCombo.selectedItem as? Profile ?: Profile.DEBUG,
        port = (portCombo.editor.item as? String)?.trim().orEmpty(),
        baud = ((baudCombo.editor.item as? String) ?: "115200").trim().toIntOrNull() ?: -1,
        hex = display.selectedIndex == 1,
        timestamps = timestamps.isSelected,
        encoding = encoding.selectedItem as? String ?: "UTF-8",
    )

    private fun load(stored: Stored) {
        loading = true
        profileCombo.selectedItem = stored.profile
        portCombo.editor.item = stored.port
        baudCombo.editor.item = stored.baud.toString()
        display.selectedIndex = if (stored.hex) 1 else 0
        timestamps.isSelected = stored.timestamps
        encoding.selectedItem = stored.encoding
        applyButton.isEnabled = false
        resetButton.isEnabled = false
        loading = false
        dirty = false
    }

    private fun applyDraft(): Boolean {
        val draft = readDraft()
        if (draft.baud <= 0) {
            Messages.showErrorDialog(project, "波特率必须是正整数", "本机设置")
            return false
        }
        val serialWasOpen = service.serialSnapshot().open
        val oldPort = service.serialSnapshot().settings.port
        val oldBaud = service.serialSnapshot().settings.baud
        service.applyLocalSettings(
            profile = draft.profile,
            port = draft.port,
            baud = draft.baud,
            hex = draft.hex,
            timestamps = draft.timestamps,
            encoding = draft.encoding,
        )
        initial = draft
        dirty = false
        applyButton.isEnabled = false
        resetButton.isEnabled = false
        checkStatus.text = if (serialWasOpen && (oldPort != draft.port || oldBaud != draft.baud)) {
            "已应用本机设置；已打开的串口不会静默改参数，请停止后重新打开"
        } else {
            "设置已应用到本机"
        }
        return true
    }

    private fun reset() {
        load(readStored())
        checkStatus.text = "已重置为磁盘上的本机设置"
    }

    private fun checkCurrentTools() {
        val tools = snapshot.tools
        checkStatus.text = "检查中…"
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "GD32 Assistant：检查当前工具配置", true) {
            override fun run(indicator: ProgressIndicator) {
                val report = ToolDetector(DefaultProcessRunner()).detect(tools) { indicator.isCanceled }
                val text = EnvironmentReportRenderer.render(report)
                service.outputStore.append(io.github.gd32assistant.state.OutputKind.SYSTEM, "\n=== 检查当前工具配置 ===\n$text")
                ApplicationManager.getApplication().invokeLater {
                    if (project.isDisposed) return@invokeLater
                    checkStatus.text = report.summary
                    TextDialog(project, "GD32 工具环境（当前配置）", text).show()
                }
            }
        })
    }

    private fun reloadPorts() {
        val items = SerialPorts.list()
        portCombo.model = DefaultComboBoxModel(items.toTypedArray())
        if (items.isNotEmpty() && (portCombo.editor.item as? String).isNullOrBlank()) portCombo.editor.item = items.first()
        checkStatus.text = "串口列表已刷新（${items.size} 个）"
    }

    private fun onSnapshot(next: ProjectSnapshot) {
        snapshot = next
        SwingUtilities.invokeLater {
            if (project.isDisposed) return@invokeLater
            refreshTools(next)
            if (!dirty) {
                profileCombo.selectedItem = next.profile
            }
            applyButton.isEnabled = dirty
        }
    }

    private fun refreshTools(next: ProjectSnapshot) {
        val tools = next.tools
        val missing = buildList {
            if (!tools.hasCmake) add("CMake")
            if (!tools.hasNinja) add("Ninja")
            if (!tools.hasPython) add("Python 3")
            if (!tools.hasArmGcc) add("Arm GCC")
            if (!tools.hasOpenOcd) add("OpenOCD")
        }
        toolsLabel.text = when {
            missing.isEmpty() -> "CMake · Ninja · Python 3 · Arm GCC · OpenOCD 已配置"
            missing.size == 5 -> "未配置（仍可打开工程；相关任务会禁用）"
            else -> "缺少：${missing.joinToString("、")}"
        }
        toolsLabel.toolTipText = "打开 Settings → Tools → GD32 Assistant 编辑实际路径"
    }

    override fun isDirty(): Boolean = dirty

    override fun apply(): Boolean = applyDraft()

    override fun dispose() {
        service.unregisterDraftGuard(this)
    }
}
