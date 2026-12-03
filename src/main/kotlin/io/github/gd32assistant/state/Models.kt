package io.github.gd32assistant.state

import io.github.gd32assistant.domain.DeviceDefinition
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.domain.ProjectDetector
import io.github.gd32assistant.domain.TaskReport
import io.github.gd32assistant.execution.TaskState
import io.github.gd32assistant.tasks.TaskEffect
import io.github.gd32assistant.tools.ToolchainSnapshot

/** Snapshot of the current task gate. Read-only for the UI. */
data class TaskRuntime(
    val busy: Boolean = false,
    val currentTaskId: String? = null,
    val currentLabel: String? = null,
    val state: TaskState = TaskState.IDLE,
    val detail: String = "就绪",
    val canCancel: Boolean = false,
    val operationProfile: Profile? = null,
    val startedAtMillis: Long? = null,
    val effects: Set<TaskEffect> = emptySet(),
) {
    companion object {
        val IDLE = TaskRuntime()
    }
}

/** Whether the artifact currently shown belongs to the selected profile and is still valid. */
data class ArtifactState(
    val profile: Profile,
    val elfPath: String?,
    val elfExists: Boolean,
    val stale: Boolean = false,
    val builtAtMillis: Long? = null,
    val firmwareBytes: Long? = null,
)

/** Feature switches used for honest partial-delivery states (never a fake available task). */
object Features {
    /** Flipped in N5 when the real serial transport and PTY tests land. */
    @Volatile
    var serialMonitorAvailable: Boolean = true
}

/** Immutable UI/service snapshot. Pages re-render from this; they never mutate it. */
data class ProjectSnapshot(
    val detection: ProjectDetector.Detection,
    val config: ProjectConfig? = null,
    val device: DeviceDefinition? = null,
    val tools: ToolchainSnapshot,
    val profile: Profile = Profile.DEBUG,
    val runtime: TaskRuntime = TaskRuntime.IDLE,
    val artifact: ArtifactState? = null,
    val serialOpen: Boolean = false,
    val lastReport: TaskReport? = null,
    val lastLogPath: String? = null,
    val needsReconfigure: Boolean = false,
) {
    val isSupported: Boolean get() = detection is ProjectDetector.Detection.Supported
    val isCorrupt: Boolean get() = detection is ProjectDetector.Detection.Corrupt

    /** Reason the project cannot be operated on, or null when it is supported. */
    val unsupportedReason: String?
        get() = when (val d = detection) {
            is ProjectDetector.Detection.Supported -> null
            is ProjectDetector.Detection.Unsupported -> d.reason
            is ProjectDetector.Detection.Corrupt -> d.reason
            else -> "未知的工程状态"
        }
}

/**
 * A page registers itself while it holds unsaved changes. The dispatcher asks once before a
 * configuration-dependent task, so a draft is never silently dropped or silently applied.
 */
interface DraftGuard {
    val label: String
    fun isDirty(): Boolean

    /** Apply the draft and return true when execution may continue. */
    fun apply(): Boolean
}
