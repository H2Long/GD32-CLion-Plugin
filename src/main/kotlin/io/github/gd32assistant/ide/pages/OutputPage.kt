package io.github.gd32assistant.ide.pages

import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import io.github.gd32assistant.execution.TaskState
import io.github.gd32assistant.ide.Gd32TaskDispatcher
import io.github.gd32assistant.ide.Gd32Ui
import io.github.gd32assistant.state.Gd32ProjectService
import io.github.gd32assistant.state.OutputKind
import io.github.gd32assistant.state.ProjectSnapshot
import java.awt.BorderLayout
import java.awt.datatransfer.StringSelection
import javax.swing.JPanel
import javax.swing.Timer

/**
 * Output tab. Uses the native [ConsoleView] instead of a custom page, adds a small header with the
 * current task id/name/profile/result and batches output-store chunks to the EDT at a fixed cadence
 * instead of one invokeLater per chunk.
 */
class OutputPage(
    private val project: Project,
    private val service: Gd32ProjectService,
) : JPanel(BorderLayout()), Disposable {

    private val dispatcher = Gd32TaskDispatcher(project)
    private val console: ConsoleView = TextConsoleBuilderFactory.getInstance().createBuilder(project).getConsole()
    private val serialPanel = SerialPanel(project, service)
    private val header = JBLabel("当前没有任务输出")
    private val result = Gd32Ui.mutedLabel(" ")
    private var follow = true
    private var lastFlushAt = 0L

    private val flushTimer = Timer(60) { flush() }

    private val toolbar = ActionManager.getInstance().createActionToolbar(
        "GD32OutputToolbar",
        DefaultActionGroup().apply {
            addAll(*console.createConsoleActions())
            addSeparator()
            add(action("复制全部输出", "复制有界输出缓冲的全文", AllIcons.Actions.Copy) {
                CopyPasteManager.getInstance().setContents(StringSelection(service.outputStore.fullText()))
            })
            add(action("打开完整日志", "打开最近一次任务的日志文件", AllIcons.Actions.ListFiles) {
                dispatcher.execute("openLog")
            })
            add(action("停止当前任务", "取消正在运行的任务", AllIcons.Actions.Suspend) {
                service.cancelTask()
            })
        },
        true,
    ).apply {
        targetComponent = this@OutputPage
    }

    init {
        border = JBUI.Borders.empty(6)
        val top = JPanel(BorderLayout()).apply {
            add(header, BorderLayout.NORTH)
            add(result, BorderLayout.CENTER)
        }
        val split = javax.swing.JSplitPane(
            javax.swing.JSplitPane.VERTICAL_SPLIT,
            console.component,
            serialPanel,
        ).apply {
            border = JBUI.Borders.empty()
            resizeWeight = 0.62
            dividerSize = JBUI.scale(4)
        }
        add(top, BorderLayout.NORTH)
        add(split, BorderLayout.CENTER)
        add(toolbar.component, BorderLayout.SOUTH)
        Disposer.register(this, console)
        Disposer.register(this, serialPanel)
        Disposer.register(this) { flushTimer.stop() }
        service.addListener(this) { onSnapshot(it) }
        flushTimer.start()
    }

    private fun onSnapshot(snapshot: ProjectSnapshot) {
        if (project.isDisposed) return
        javax.swing.SwingUtilities.invokeLater {
            val runtime = snapshot.runtime
            header.text = if (runtime.busy) {
                "任务：${runtime.currentTaskId ?: ""} · ${runtime.currentLabel ?: ""} · " +
                    "${runtime.operationProfile?.displayName ?: snapshot.profile.displayName} · " +
                    Gd32Ui.stateLabel(runtime.state)
            } else if (runtime.currentLabel != null) {
                "上次任务：${runtime.currentLabel} · ${runtime.operationProfile?.displayName ?: snapshot.profile.displayName} · " +
                    Gd32Ui.stateLabel(runtime.state)
            } else {
                "当前没有任务输出"
            }
            result.text = when {
                runtime.busy -> runtime.detail
                snapshot.lastReport != null -> snapshot.lastReport.message
                else -> "构建、检查、烧录和串口输出会显示在这里"
            }
        }
    }

    private fun flush() {
        if (project.isDisposed) return
        if (!project.isOpen) return
        serialPanel.drainChunks()
        val chunks = service.outputStore.drain()
        if (chunks.isEmpty()) return
        val builder = StringBuilder()
        for (chunk in chunks) {
            when (chunk.kind) {
                OutputKind.COMMAND -> builder.append(chunk.text)
                OutputKind.SYSTEM -> {
                    if (builder.isNotEmpty()) {
                        console.print(builder.toString(), ConsoleViewContentType.NORMAL_OUTPUT)
                        builder.setLength(0)
                    }
                    console.print(chunk.text, ConsoleViewContentType.LOG_INFO_OUTPUT)
                }

                OutputKind.SERIAL -> {
                    if (builder.isNotEmpty()) {
                        console.print(builder.toString(), ConsoleViewContentType.NORMAL_OUTPUT)
                        builder.setLength(0)
                    }
                    console.print(chunk.text, ConsoleViewContentType.LOG_DEBUG_OUTPUT)
                }

                else -> builder.append(chunk.text)
            }
        }
        if (builder.isNotEmpty()) console.print(builder.toString(), ConsoleViewContentType.NORMAL_OUTPUT)
        if (follow) console.requestScrollingToEnd()
        lastFlushAt = System.currentTimeMillis()
    }

    fun setFollow(value: Boolean) {
        follow = value
    }

    private fun action(text: String, description: String, icon: javax.swing.Icon, block: () -> Unit): AnAction =
        object : AnAction(text, description, icon) {
            override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
            override fun actionPerformed(e: AnActionEvent) = block()
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = when (text) {
                    "停止当前任务" -> service.snapshot().runtime.canCancel
                    else -> true
                }
            }
        }

    override fun dispose() {
        flushTimer.stop()
        service.outputStore.resetScheduled()
    }
}
