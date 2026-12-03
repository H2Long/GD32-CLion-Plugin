package io.github.gd32assistant.ide.pages

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.panels.VerticalLayout
import javax.swing.ScrollPaneConstants
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.ProjectDetector
import io.github.gd32assistant.ide.Gd32SettingsConfigurable
import io.github.gd32assistant.ide.Gd32TaskDispatcher
import io.github.gd32assistant.ide.Gd32Ui
import io.github.gd32assistant.state.Gd32ProjectService
import io.github.gd32assistant.state.ProjectSnapshot
import io.github.gd32assistant.tasks.Availability
import io.github.gd32assistant.tasks.TaskAvailability
import io.github.gd32assistant.tasks.TaskDefinition
import io.github.gd32assistant.tasks.TaskGroup
import io.github.gd32assistant.tasks.TaskRegistry
import java.awt.BorderLayout
import java.awt.CardLayout
import com.intellij.openapi.Disposable
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridLayout
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Path
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JTree
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

/**
 * The task tab: compact project summary, profile context, search, a grouped task tree and one
 * bottom status line. Every execution goes through [Gd32TaskDispatcher]; availability is always
 * recomputed from the service snapshot and never bypassed by double-click, Enter or a popup.
 */
class TasksPage(
    private val project: Project,
    private val service: Gd32ProjectService,
) : JPanel(BorderLayout()), Disposable {

    private val dispatcher = Gd32TaskDispatcher(project)

    private val projectLabel = JBLabel(" ")
    private val chipLabel = Gd32Ui.mutedLabel()
    private val profileCombo = JComboBox(Profile.entries.toTypedArray()).apply { renderer = Gd32Ui.profileRenderer() }
    private val statusLabel = JBLabel("就绪")
    private val searchField = SearchField().apply {
        maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
    }
    private val tree = JTree().apply {
        isRootVisible = false
        showsRootHandles = true
        selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
        border = JBUI.Borders.empty()
    }
    private val treeScroll = JBScrollPane(tree)
    private val emptyScroll = JBScrollPane()
    private val cards = CardLayout()
    private val center = JPanel(cards)
    private val bottomSummary = Gd32Ui.mutedLabel()
    private val stopButton = JButton("停止当前任务", AllIcons.Actions.Suspend)

    private val toolbar = ActionManager.getInstance().createActionToolbar(
        "GD32TasksToolbar",
        DefaultActionGroup(
            toolbarAction("刷新", "重新读取工程状态", AllIcons.Actions.Refresh) { service.refresh() },
            toolbarAction("工具设置", "打开 Settings → Tools → GD32 Assistant", AllIcons.General.Settings) {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, Gd32SettingsConfigurable::class.java)
                service.refresh()
            },
            toolbarAction("停止", "取消当前任务", AllIcons.Actions.Suspend) { service.cancelTask() },
        ),
        true,
    ).apply {
        targetComponent = this@TasksPage
        component.border = JBUI.Borders.emptyRight(4)
    }

    private var snapshot: ProjectSnapshot = service.snapshot()
    private var updatingProfile = false
    private var lastStructureKey: String = ""
    private val expandedGroups = mutableSetOf<String>()
    private var expandedInitialized = false
    private var selectedTaskId: String? = null

    init {
        border = JBUI.Borders.empty(10)
        add(createHeader(), BorderLayout.NORTH)
        add(center, BorderLayout.CENTER)
        add(createBottom(), BorderLayout.SOUTH)
        center.add(treeScroll, "tree")
        center.add(emptyScroll, "empty")

        profileCombo.addActionListener {
            if (updatingProfile) return@addActionListener
            val profile = profileCombo.selectedItem as? Profile ?: return@addActionListener
            if (profile != service.snapshot().profile) {
                service.setProfile(profile)
                service.refresh()
            }
        }
        stopButton.addActionListener { service.cancelTask() }
        searchField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = onSearchChanged()
            override fun removeUpdate(e: DocumentEvent) = onSearchChanged()
            override fun changedUpdate(e: DocumentEvent) = onSearchChanged()
        })
        installTreeInteractions()

        service.addListener(this) { onSnapshot(it) }
    }

    private fun createHeader(): JComponent {
        val top = JPanel(BorderLayout()).apply {
            add(
                JPanel(BorderLayout()).apply {
                    add(projectLabel.apply {
                        font = font.deriveFont(font.style or java.awt.Font.BOLD)
                        maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
                    }, BorderLayout.CENTER)
                    add(toolbar.component, BorderLayout.EAST)
                },
                BorderLayout.NORTH,
            )
            add(chipLabel, BorderLayout.CENTER)
        }
        val context = JPanel(BorderLayout()).apply {
            add(JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
                add(JBLabel("构建："))
                add(profileCombo)
            }, BorderLayout.WEST)
            add(statusLabel.apply {
                horizontalAlignment = JBLabel.LEFT
                border = JBUI.Borders.emptyLeft(8)
            }, BorderLayout.CENTER)
        }
        return JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = JBUI.Borders.emptyBottom(8)
            add(top)
            add(Box.createVerticalStrut(JBUI.scale(4)))
            add(context)
            add(Box.createVerticalStrut(JBUI.scale(6)))
            add(searchField)
        }
    }

    private fun createBottom(): JComponent = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.emptyTop(6)
        add(bottomSummary, BorderLayout.CENTER)
        add(stopButton, BorderLayout.EAST)
    }

    private fun installTreeInteractions() {
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isRightMouseButton(e)) {
                    showPopup(e)
                    return
                }
                if (e.clickCount == 2) {
                    selectedTask()?.let { dispatcher.execute(it.id) }
                    return
                }
                val path = tree.getPathForLocation(e.x, e.y) ?: return
                val node = path.lastPathComponent as? DefaultMutableTreeNode ?: return
                if (node.userObject is GroupNode) {
                    if (tree.isExpanded(path)) tree.collapsePath(path) else tree.expandPath(path)
                    syncExpandedState()
                } else {
                    selectedTaskId = (node.userObject as? TaskNode)?.definition?.id
                    showSelectedReason()
                }
            }
        })
        tree.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                val node = tree.lastSelectedPathComponent as? DefaultMutableTreeNode ?: return
                when (e.keyCode) {
                    KeyEvent.VK_ENTER -> (node.userObject as? TaskNode)?.let { dispatcher.execute(it.definition.id) }
                    KeyEvent.VK_SPACE -> if (node.userObject is GroupNode) {
                        val path = TreePath(node.path)
                        if (tree.isExpanded(path)) tree.collapsePath(path) else tree.expandPath(path)
                        syncExpandedState()
                    }
                }
            }
        })
        tree.addTreeSelectionListener {
            val node = tree.lastSelectedPathComponent as? DefaultMutableTreeNode ?: return@addTreeSelectionListener
            selectedTaskId = (node.userObject as? TaskNode)?.definition?.id
            showSelectedReason()
        }
    }

    private fun showPopup(e: MouseEvent) {
        val path = tree.getPathForLocation(e.x, e.y) ?: return
        tree.selectionPath = path
        val node = path.lastPathComponent as? DefaultMutableTreeNode ?: return
        val task = (node.userObject as? TaskNode)?.definition ?: return
        val availability = TaskAvailability.evaluate(task, snapshot)
        val menu = JPopupMenu()
        menu.add(JMenuItem("执行", Gd32Ui.taskIcon(task.iconKey)).apply {
            isEnabled = availability is Availability.Available
            addActionListener { dispatcher.execute(task.id) }
        })
        menu.add(JMenuItem("查看不可用原因", AllIcons.General.Information).apply {
            isEnabled = availability is Availability.Disabled
            addActionListener { (availability as? Availability.Disabled)?.let { Gd32Ui.showDisabled(project, it.reason) } }
        })
        menu.add(JMenuItem("复制任务 ID", AllIcons.Actions.Copy).apply {
            addActionListener {
                java.awt.Toolkit.getDefaultToolkit().systemClipboard
                    .setContents(java.awt.datatransfer.StringSelection(task.id), null)
            }
        })
        menu.show(tree, e.x, e.y)
    }

    private fun showSelectedReason() {
        if (snapshot.runtime.busy) return
        val task = selectedTask() ?: return
        val availability = TaskAvailability.evaluate(task, snapshot)
        if (availability is Availability.Disabled) {
            statusLabel.text = "${task.label}：${availability.reason}"
        } else {
            statusLabel.text = "任务状态：${Gd32Ui.stateLabel(snapshot.runtime.state)} · ${snapshot.runtime.detail}"
        }
    }

    private fun onSearchChanged() {
        rebuildTree()
    }

    private fun onSnapshot(next: ProjectSnapshot) {
        snapshot = next
        if (project.isDisposed) return
        onEdt {
            projectLabel.text = truncate(project.name, 48)
            projectLabel.toolTipText = project.basePath ?: project.name
            val supported = next.detection as? ProjectDetector.Detection.Supported
            chipLabel.text = if (supported != null) Gd32Ui.chipSummary(next) else "未配置为 GD32 工程"
            chipLabel.toolTipText = supported?.projectRoot?.toString()
            updatingProfile = true
            profileCombo.selectedItem = next.profile
            updatingProfile = false
            profileCombo.isEnabled = !next.runtime.busy
            val stateText = Gd32Ui.stateLabel(next.runtime.state)
            val detail = next.runtime.detail
            statusLabel.text = if (detail.isBlank() || detail == stateText || detail == "就绪") {
                "任务状态：$stateText"
            } else {
                "任务状态：$stateText · $detail"
            }
            stopButton.isEnabled = next.runtime.canCancel && next.runtime.busy
            bottomSummary.text = buildString {
                append(next.profile.displayName)
                append(" · ")
                append(Gd32Ui.configSummary(next))
                if (next.needsReconfigure) append(" · 配置已更新，需重新配置")
                if (next.artifact?.stale == true) append(" · 固件可能已过期")
                if (next.artifact?.elfExists == true && next.artifact.stale == false) append(" · ELF 可用")
            }

            val key = structureKey(next)
            if (key != lastStructureKey) {
                lastStructureKey = key
                rebuildTree()
                showEmptyState(next)
            } else {
                tree.repaint()
            }
            cards.show(center, if (next.isSupported) "tree" else "empty")
        }
    }

    private fun structureKey(next: ProjectSnapshot): String {
        val detection = when (val d = next.detection) {
            is ProjectDetector.Detection.Supported -> "supported:${d.projectRoot}"
            is ProjectDetector.Detection.Unsupported -> "unsupported:${d.reason}"
            is ProjectDetector.Detection.Corrupt -> "corrupt:${d.reason}"
            else -> "unknown"
        }
        return "$detection|${searchField.text}"
    }

    private fun rebuildTree() {
        val previous = selectedTaskId
        if (!expandedInitialized) {
            TaskRegistry.groups.forEach { expandedGroups += it.id }
            expandedInitialized = true
        }
        val root = DefaultMutableTreeNode()
        val search = searchField.text.trim()
        for (group in TaskRegistry.groups) {
            val tasks = TaskRegistry.forGroup(group).filter { task ->
                search.isEmpty() ||
                    task.label.contains(search, ignoreCase = true) ||
                    task.description.contains(search, ignoreCase = true) ||
                    task.id.contains(search, ignoreCase = true)
            }
            if (tasks.isEmpty() && search.isNotEmpty() && !group.label.contains(search, ignoreCase = true)) continue
            val groupNode = DefaultMutableTreeNode(GroupNode(group))
            tasks.forEach { groupNode.add(DefaultMutableTreeNode(TaskNode(it))) }
            root.add(groupNode)
        }
        tree.model = DefaultTreeModel(root)
        tree.cellRenderer = TaskTreeRenderer { snapshot }
        expandGroups(root)
        previous?.let { selectTask(it) }
        showSelectedReason()
    }

    private fun expandGroups(root: DefaultMutableTreeNode) {
        for (i in 0 until root.childCount) {
            val groupNode = root.getChildAt(i) as DefaultMutableTreeNode
            val group = (groupNode.userObject as? GroupNode)?.group ?: continue
            val fullPath = TreePath(groupNode.path)
            if (searchField.text.isNotBlank() || group.id in expandedGroups) {
                tree.expandPath(fullPath)
            } else {
                tree.collapsePath(fullPath)
            }
        }
    }

    private fun syncExpandedState() {
        val root = tree.model.root as? DefaultMutableTreeNode ?: return
        expandedGroups.clear()
        for (i in 0 until root.childCount) {
            val groupNode = root.getChildAt(i) as DefaultMutableTreeNode
            val group = (groupNode.userObject as? GroupNode)?.group ?: continue
            if (tree.isExpanded(TreePath(groupNode.path))) expandedGroups += group.id
        }
    }

    private fun selectTask(id: String) {
        val root = tree.model.root as? DefaultMutableTreeNode ?: return
        for (i in 0 until root.childCount) {
            val group = root.getChildAt(i) as DefaultMutableTreeNode
            for (j in 0 until group.childCount) {
                val taskNode = group.getChildAt(j) as DefaultMutableTreeNode
                if ((taskNode.userObject as? TaskNode)?.definition?.id == id) {
                    tree.selectionPath = TreePath(taskNode.path)
                    return
                }
            }
        }
    }

    private fun selectedTask(): TaskDefinition? =
        (tree.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject.let { (it as? TaskNode)?.definition }

    private fun showEmptyState(next: ProjectSnapshot) {
        val panel = JPanel(VerticalLayout(JBUI.scale(8)))
        panel.border = JBUI.Borders.empty(12)
        val description = when (val detection = next.detection) {
            is ProjectDetector.Detection.Supported -> "工程已识别。"
            is ProjectDetector.Detection.Unsupported -> detection.reason
            is ProjectDetector.Detection.Corrupt -> detection.reason
            else -> "工程状态未知"
        }
        panel.add(Gd32Ui.sectionTitle(
            if (next.isCorrupt) "GD32 工程配置损坏" else "当前项目尚未配置为 GD32 工程",
        ))
        panel.add(wrappingText(description))
        panel.add(wrappingText("新建工程会使用内置模板生成完整的 CMake 交叉编译工程；采用现有工程只在关键模板文件齐全时写入可分享元数据。"))
        val buttons = JPanel(GridLayout(0, 2, 8, 8))
        buttons.add(button("新建 GD32 工程…") { dispatcher.execute("newProject") })
        buttons.add(button("选择已生成工程…") { chooseProject() })
        if (next.isCorrupt) {
            buttons.add(button("打开 project.json") { openProjectJson() })
            buttons.add(button("重新检测") { service.refresh() })
        } else {
            val root = project.basePath?.let { Path.of(it) }
            val hasTemplate = root != null && ProjectDetector.REQUIRED_FILES.all { java.nio.file.Files.isRegularFile(root.resolve(it)) }
            if (hasTemplate) {
                buttons.add(button("采用此工程…") { dispatcher.execute("adoptProject") })
            }
            buttons.add(button("工具设置") {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, Gd32SettingsConfigurable::class.java)
            })
        }
        buttons.add(button("检查环境") { dispatcher.execute("checkTools") })
        buttons.add(button("使用说明") { dispatcher.execute("help") })
        panel.add(buttons)
        emptyScroll.setViewportView(panel)
        emptyScroll.verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
        emptyScroll.horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    }

    private fun chooseProject() {
        val descriptor = com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
            .createSingleFolderDescriptor()
            .withTitle("选择已生成的 GD32 工程")
        val file = com.intellij.openapi.fileChooser.FileChooser.chooseFile(descriptor, project, null) ?: return
        LocalFileSystem.getInstance().refreshAndFindFileByPath(file.path)
        com.intellij.ide.impl.ProjectUtil.openOrImport(file.path, project, true)
    }

    private fun openProjectJson() {
        val root = project.basePath?.let { Path.of(it) } ?: return
        val file = root.resolve(".gd32/project.json")
        if (!java.nio.file.Files.isRegularFile(file)) {
            Gd32Ui.showDisabled(project, "文件不存在：$file")
            return
        }
        val virtual = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file) ?: return
        com.intellij.openapi.fileEditor.FileEditorManager.getInstance(project).openFile(virtual, true)
    }

    private fun button(text: String, action: () -> Unit): JButton = JButton(text).apply {
        addActionListener { action() }
    }

    private fun wrappingText(text: String): JBTextArea = JBTextArea(text).apply {
        isEditable = false
        isOpaque = false
        lineWrap = true
        wrapStyleWord = true
        font = JBLabel().font
        foreground = UIUtil.getLabelForeground()
        border = JBUI.Borders.empty()
        maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
    }

    private fun truncate(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max - 1) + "…"

    private fun toolbarAction(
        text: String,
        description: String,
        icon: javax.swing.Icon,
        action: () -> Unit,
    ): AnAction = object : AnAction(text, description, icon) {
        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

        override fun actionPerformed(e: AnActionEvent) {
            action()
        }

        override fun update(e: AnActionEvent) {
            e.presentation.isEnabled = when (text) {
                "停止" -> service.snapshot().runtime.canCancel
                else -> true
            }
        }
    }

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
    }

    override fun dispose() {
        // The service owns the coordinator; closing a tab must not cancel a running build.
    }

    /** Minimal placeholder-capable search field; the platform client property is not rendered here. */
    private class SearchField : JBTextField() {
        override fun paintComponent(g: java.awt.Graphics) {
            super.paintComponent(g)
            if (text.isEmpty() && !hasFocus()) {
                val g2 = g.create()
                try {
                    g2.color = UIUtil.getInactiveTextColor()
                    g2.font = font
                    val metrics = g2.fontMetrics
                    g2.drawString("搜索任务…", insets.left + 3, (height + metrics.ascent) / 2 - 1)
                } finally {
                    g2.dispose()
                }
            }
        }
    }

    private data class GroupNode(val group: TaskGroup)
    private data class TaskNode(val definition: TaskDefinition)

    private class TaskTreeRenderer(
        private val snapshotProvider: () -> ProjectSnapshot,
    ) : ColoredTreeCellRenderer() {
        override fun customizeCellRenderer(
            tree: JTree,
            value: Any?,
            selected: Boolean,
            expanded: Boolean,
            leaf: Boolean,
            row: Int,
            hasFocus: Boolean,
        ) {
            val node = value as? DefaultMutableTreeNode ?: return
            when (val user = node.userObject) {
                is GroupNode -> {
                    icon = AllIcons.Nodes.Folder
                    append(user.group.label, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                    toolTipText = null
                }

                is TaskNode -> {
                    icon = Gd32Ui.taskIcon(user.definition.iconKey)
                    val availability = TaskAvailability.evaluate(user.definition, snapshotProvider())
                    if (availability is Availability.Disabled) {
                        append(
                            user.definition.label,
                            SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, UIUtil.getInactiveTextColor()),
                        )
                        toolTipText = availability.reason
                    } else {
                        append(user.definition.label, SimpleTextAttributes.REGULAR_ATTRIBUTES)
                        toolTipText = user.definition.description
                    }
                }

                else -> append(value?.toString() ?: "")
            }
        }
    }
}
