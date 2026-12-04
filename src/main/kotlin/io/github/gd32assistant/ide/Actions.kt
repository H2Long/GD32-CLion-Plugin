package io.github.gd32assistant.ide

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.wm.ToolWindowManager
import io.github.gd32assistant.domain.ValidationException
import io.github.gd32assistant.template.ProjectGenerator
import io.github.gd32assistant.wizard.CreateGd32ProjectUseCase
import java.nio.file.Path

/** Tools → GD32 Assistant → 新建工程。Works with or without an open project. */
class Gd32NewProjectAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        openWizard(e.project)
    }

    companion object {
        const val TOOL_WINDOW_ID = "GD32 Assistant"

        fun openWizard(project: Project?) {
            val request = Gd32NewProjectDialog(project).showRequest() ?: return
            var created: Path? = null
            var failure: Throwable? = null
            val useCase = CreateGd32ProjectUseCase()
            ProgressManager.getInstance().run(object : Task.Modal(project, "创建 GD32 工程", true) {
                override fun run(indicator: ProgressIndicator) {
                    try {
                        created = useCase.create(
                            projectRoot = request.targetDirectory,
                            config = request.config,
                            tools = request.tools,
                            hostPreparedTarget = false,
                        ) { indicator.isCanceled }.projectRoot
                    } catch (e: ProjectGenerator.CancelledException) {
                        // Reported by onCancel; nothing was committed.
                    } catch (e: Throwable) {
                        failure = e
                    }
                }

                override fun onCancel() {
                    Gd32Notifications.warn(project, "GD32 Assistant", "已取消创建工程，目标目录未修改。")
                }

                override fun onSuccess() {
                    val path = created
                    if (path == null) {
                        val error = failure
                        val detail = when (error) {
                            is ValidationException -> error.issues.joinToString("\n") { it.toString() }
                            else -> error?.message ?: "未知错误"
                        }
                        Messages.showErrorDialog(project, detail, "创建 GD32 工程失败")
                        return
                    }
                    io.github.gd32assistant.wizard.RecentDeviceSettings.getInstance().remember(request.config.deviceId)
                    LocalFileSystem.getInstance().refreshAndFindFileByIoFile(path.toFile())
                    Gd32Notifications.info(project, "GD32 Assistant", "工程已创建：$path")
                    ProjectUtil.openOrImport(path.toString(), project, true)
                }
            })
        }
    }
}

/** Opens/focuses the GD32 Assistant tool window for the current project. */
class Gd32OpenPanelAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(Gd32NewProjectAction.TOOL_WINDOW_ID)
        if (toolWindow == null) {
            Gd32Notifications.warn(project, "GD32 Assistant", "工具窗口未注册，请检查插件是否完整安装")
            return
        }
        toolWindow.activate(null)
    }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null
    }
}

/** Jumps directly to Settings → Tools → GD32 Assistant. */
class Gd32SettingsAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        ShowSettingsUtil.getInstance().showSettingsDialog(e.project, Gd32SettingsConfigurable::class.java)
    }
}
