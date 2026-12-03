package io.github.gd32assistant.ide

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import javax.swing.Action
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel

/** Read-only text viewer with a copy button (used by the debug guide and the task report). */
class TextDialog(
    private val project: Project?,
    private val windowTitle: String,
    text: String,
    private val okText: String = "关闭",
) : DialogWrapper(project, false) {

    private val area = JBTextArea(text).apply {
        isEditable = false
        lineWrap = false
        font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scaleFontSize(12f))
        caretPosition = 0
    }

    init {
        title = windowTitle
        setOKButtonText(okText)
        init()
    }

    override fun createCenterPanel(): JComponent {
        val copy = JButton("复制到剪贴板").apply {
            addActionListener {
                com.intellij.openapi.ide.CopyPasteManager.getInstance()
                    .setContents(java.awt.datatransfer.StringSelection(area.text))
            }
        }
        val header = JPanel(BorderLayout()).apply {
            add(JBLabel(windowTitle), BorderLayout.CENTER)
            add(copy, BorderLayout.EAST)
        }
        val panel = JPanel(BorderLayout(0, 6))
        panel.add(header, BorderLayout.NORTH)
        panel.add(JBScrollPane(area), BorderLayout.CENTER)
        panel.preferredSize = Dimension(JBUI.scale(760), JBUI.scale(520))
        return panel
    }

    override fun createActions(): Array<Action> = arrayOf(okAction)
}

/** Explicit write-Flash confirmation. Cancel means no hardware process is started at all. */
class FlashConfirmDialog(
    project: Project,
    summaryLines: List<String>,
) : DialogWrapper(project, false) {

    private val text = summaryLines.joinToString("\n")

    init {
        title = "确认烧录 GD32F303CCT6"
        setOKButtonText("烧录并校验")
        setCancelButtonText("取消")
        init()
    }

    override fun createCenterPanel(): JComponent {
        val area = JBTextArea(text).apply {
            isEditable = false
            lineWrap = false
            font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scaleFontSize(12f))
        }
        val warning = JBLabel(
            "确认后将擦写目标 Flash 中的应用固件。取消不会启动任何硬件操作。",
        )
        val panel = JPanel(BorderLayout(0, 8))
        panel.add(warning, BorderLayout.NORTH)
        panel.add(JBScrollPane(area), BorderLayout.CENTER)
        panel.preferredSize = Dimension(JBUI.scale(700), JBUI.scale(380))
        return panel
    }
}
