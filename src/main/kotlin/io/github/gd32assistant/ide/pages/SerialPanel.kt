package io.github.gd32assistant.ide.pages

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.gd32assistant.ide.Gd32Ui
import io.github.gd32assistant.serial.HexFormat
import io.github.gd32assistant.serial.LineEnding
import io.github.gd32assistant.serial.SerialSnapshot
import io.github.gd32assistant.serial.SerialState
import io.github.gd32assistant.state.Gd32ProjectService
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JCheckBox
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants

/**
 * Dedicated serial monitor area inside the Output tab. Build output and serial data use separate
 * widgets, so a high-throughput firmware log never mixes into stderr/stdout of CMake.
 */
class SerialPanel(
    private val project: Project,
    private val service: Gd32ProjectService,
) : JPanel(BorderLayout()), Disposable {

    private val status = Gd32Ui.mutedLabel("串口未打开")
    private val display = JBTextArea().apply {
        isEditable = false
        lineWrap = false
        font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scaleFontSize(12f))
        background = UIUtil.getPanelBackground()
    }
    private val scroll = JBScrollPane(display).apply {
        verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS
        horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED
    }
    private val openButton = JButton("打开监视", AllIcons.Actions.Execute)
    private val stopButton = JButton("停止", AllIcons.Actions.Suspend)
    private val clearButton = JButton("清屏", AllIcons.Actions.GC)
    private val pauseButton = JButton("暂停显示", AllIcons.Actions.Pause).apply { isSelected = false }
    private val hexToggle = JCheckBox("HEX")
    private val timestampToggle = JCheckBox("时间戳")
    private val sendField = JBTextField()
    private val lineEnding = JComboBox(LineEnding.entries.toTypedArray()).apply {
        selectedItem = LineEnding.LF
        renderer = object : javax.swing.DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: javax.swing.JList<*>?,
                value: Any?,
                index: Int,
                isSelected: Boolean,
                cellHasFocus: Boolean,
            ) = super.getListCellRendererComponent(list, (value as? LineEnding)?.label, index, isSelected, cellHasFocus)
        }
    }
    private val sendButton = JButton("发送", AllIcons.Actions.Upload)

    @Volatile
    private var paused = false

    @Volatile
    private var disposed = false
    private var savedDisplayOptions: Pair<Boolean, Boolean>? = null

    init {
        border = JBUI.Borders.emptyTop(4)
        add(createHeader(), BorderLayout.NORTH)
        add(scroll, BorderLayout.CENTER)
        add(createSendBar(), BorderLayout.SOUTH)
        openButton.addActionListener { open() }
        stopButton.addActionListener { service.stopSerial(); render(service.serialSnapshot()) }
        clearButton.addActionListener { service.serialMonitor.clearDisplay(); display.text = "" }
        pauseButton.addActionListener {
            paused = !paused
            pauseButton.text = if (paused) "恢复显示" else "暂停显示"
            pauseButton.isSelected = paused
        }
        sendButton.addActionListener { send() }
        sendField.addActionListener { send() }
        syncDisplayOptions()
        render(service.serialSnapshot())
    }

    private fun createHeader(): JPanel = JPanel(BorderLayout()).apply {
        add(JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
            add(JBLabel("串口监视").apply { font = font.deriveFont(font.style or Font.BOLD) })
            add(openButton)
            add(stopButton)
            add(clearButton)
            add(pauseButton)
            add(hexToggle)
            add(timestampToggle)
        }, BorderLayout.NORTH)
        add(status, BorderLayout.SOUTH)
    }

    private fun createSendBar(): JPanel = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.emptyTop(4)
        add(sendField, BorderLayout.CENTER)
        add(JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
            add(lineEnding)
            add(sendButton)
        }, BorderLayout.EAST)
    }

    private fun open() {
        val settings = service.localSerialSettings()
        if (settings.port.isBlank()) {
            Gd32Ui.showDisabled(project, "请先在“设置”页选择串口（本机设置，不会写入工程）。")
            return
        }
        val error = service.startSerial(settings)
        if (error != null) {
            appendNotice("打开失败：$error")
        } else {
            appendNotice("已打开 ${settings.port} @ ${settings.baud}，等待设备数据。")
        }
        render(service.serialSnapshot())
    }

    private fun send() {
        val text = sendField.text
        val error = service.sendSerial(text, lineEnding.selectedItem as? LineEnding ?: LineEnding.LF)
        if (error != null) {
            appendNotice(error)
        } else {
            sendField.text = ""
            appendLocal("> $text")
        }
    }

    /** Called from the output page timer; drains serial chunks on the EDT. */
    fun drainChunks() {
        if (disposed || project.isDisposed) return
        // The 60 ms output-page timer coalesces status updates as well as data. Posting an EDT
        // runnable for every serial read could otherwise grow an unbounded Swing event queue.
        render(service.serialSnapshot())
        syncDisplayOptions()
        if (paused) return
        val chunks = service.serialMonitor.drain()
        if (chunks.isEmpty()) return
        val builder = StringBuilder()
        for (chunk in chunks) {
            val body = if (hexToggle.isSelected && chunk.raw != null) {
                HexFormat.format(chunk.raw)
            } else {
                chunk.text
            }
            if (body.isNotEmpty() && timestampToggle.isSelected) {
                builder.append("[").append(TIME.format(Instant.ofEpochMilli(chunk.timestampMillis))).append("] ")
            }
            builder.append(body)
        }
        appendLocal(builder.toString())
    }

    private fun appendNotice(text: String) {
        appendLocal("\n[监视] $text\n")
    }

    private fun appendLocal(text: String) {
        if (disposed || project.isDisposed) return
        val doc = display.document
        val tail = text.takeLast(MAX_DISPLAY_CHARS)
        val trim = (doc.length + tail.length - MAX_DISPLAY_CHARS).coerceAtLeast(0)
        if (trim > 0) doc.remove(0, trim)
        doc.insertString(doc.length, tail, null)
        if (scroll.verticalScrollBar != null) {
            display.caretPosition = doc.length
        }
    }

    private fun render(snapshot: SerialSnapshot) {
        status.text = buildString {
            append(
                when (snapshot.state) {
                    SerialState.CLOSED -> "未打开"
                    SerialState.OPENING -> "打开中"
                    SerialState.OPEN -> "已打开"
                    SerialState.ERROR -> "错误"
                    else -> "未知"
                },
            )
            if (snapshot.settings.port.isNotBlank()) {
                append(" · ${snapshot.settings.port} @ ${snapshot.settings.baud}")
            }
            append(" · RX ${snapshot.bytesRead} B / TX ${snapshot.bytesWritten} B")
            if (snapshot.droppedChunks > 0) append(" · 丢弃 ${snapshot.droppedChunks} 块")
            snapshot.error?.let { append(" · $it") }
        }
        status.toolTipText = status.text
        openButton.isEnabled = snapshot.state != SerialState.OPEN && snapshot.state != SerialState.OPENING
        stopButton.isEnabled = snapshot.state == SerialState.OPEN || snapshot.state == SerialState.OPENING
        sendButton.isEnabled = snapshot.open
    }

    private fun syncDisplayOptions() {
        val saved = service.getLocalHexDisplay() to service.getLocalTimestamps()
        if (savedDisplayOptions == saved) return
        savedDisplayOptions = saved
        hexToggle.isSelected = saved.first
        timestampToggle.isSelected = saved.second
    }

    override fun dispose() {
        // The project service owns the session and closes it on project disposal. Recreating a
        // view must not disconnect the user's monitor.
        disposed = true
    }

    companion object {
        private const val MAX_DISPLAY_CHARS = 1024 * 1024
        private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())
    }
}
