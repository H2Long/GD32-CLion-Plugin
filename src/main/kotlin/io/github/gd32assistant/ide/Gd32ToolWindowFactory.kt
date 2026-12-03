package io.github.gd32assistant.ide

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.content.ContentManager
import io.github.gd32assistant.ide.pages.OutputPage
import io.github.gd32assistant.ide.pages.ProjectConfigPage
import io.github.gd32assistant.ide.pages.SettingsPage
import io.github.gd32assistant.ide.pages.TasksPage
import io.github.gd32assistant.state.Gd32ProjectService
import javax.swing.JComponent

/**
 * Creates exactly four standard Content tabs — 任务 / 设置 / 工程配置 / 输出 — and no nested tab
 * group. Pages subscribe to the single project service; closing the tool window does not cancel a
 * running task.
 */
class Gd32ToolWindowFactory : ToolWindowFactory {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val service = Gd32ProjectService.getInstance(project)
        val contentManager = toolWindow.contentManager
        contentManager.removeAllContents(true)

        add(contentManager, "任务", TasksPage(project, service))
        add(contentManager, "设置", SettingsPage(project, service))
        add(contentManager, "工程配置", ProjectConfigPage(project, service))
        add(contentManager, "输出", OutputPage(project, service))
        service.refresh()
    }

    private fun add(contentManager: ContentManager, title: String, page: JComponent) {
        val content = ContentFactory.getInstance().createContent(page, title, false)
        content.isCloseable = false
        if (page is Disposable) content.setDisposer(page)
        contentManager.addContent(content)
    }

    override fun shouldBeAvailable(project: Project): Boolean = true

    override fun init(toolWindow: ToolWindow) {
        toolWindow.setIcon(Gd32Icons.ToolWindow)
    }
}
