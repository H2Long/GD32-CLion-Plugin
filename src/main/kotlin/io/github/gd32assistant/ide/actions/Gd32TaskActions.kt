package io.github.gd32assistant.ide.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import io.github.gd32assistant.ide.Gd32TaskDispatcher
import io.github.gd32assistant.ide.Gd32Ui
import io.github.gd32assistant.tasks.Availability
import io.github.gd32assistant.tasks.TaskRegistry

/**
 * Base for menu/shortcut actions. Every subclass resolves the same [TaskRegistry] definition and
 * the same availability function used by the task tree; it cannot bypass a disabled reason.
 */
abstract class Gd32TaskAction(protected val taskId: String) : AnAction() {
    init {
        val definition = TaskRegistry.require(taskId)
        templatePresentation.text = definition.label
        templatePresentation.description = definition.description
        templatePresentation.icon = Gd32Ui.taskIcon(definition.iconKey)
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        Gd32TaskDispatcher(project).execute(taskId)
    }

    override fun update(e: AnActionEvent) {
        val project = e.project
        if (project == null) {
            e.presentation.isEnabled = false
            return
        }
        val availability = Gd32TaskDispatcher(project).availability(taskId)
        e.presentation.isEnabled = availability is Availability.Available
        if (availability is Availability.Disabled) {
            e.presentation.description = availability.reason
        }
    }
}

class Gd32BuildTaskAction : Gd32TaskAction("build")
class Gd32CheckTaskAction : Gd32TaskAction("check")
class Gd32FlashTaskAction : Gd32TaskAction("flash")
class Gd32ConfigureTaskAction : Gd32TaskAction("configure")
class Gd32RebuildTaskAction : Gd32TaskAction("rebuild")
class Gd32CleanTaskAction : Gd32TaskAction("clean")
class Gd32FullCleanTaskAction : Gd32TaskAction("fullClean")
class Gd32SizeTaskAction : Gd32TaskAction("size")
class Gd32MonitorOpenTaskAction : Gd32TaskAction("monitorOpen")
class Gd32MonitorStopTaskAction : Gd32TaskAction("monitorStop")
class Gd32ExportDiagnosticsTaskAction : Gd32TaskAction("exportDiagnostics")
