package io.github.gd32assistant.execution

import io.github.gd32assistant.domain.CommandResult
import io.github.gd32assistant.domain.DeviceDefinition
import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.domain.StepResult
import io.github.gd32assistant.domain.TaskReport
import io.github.gd32assistant.analysis.SizeReport
import io.github.gd32assistant.tasks.TaskDefinition
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.nio.file.Path

/** UI/state machine states. A task has exactly one terminal state per operation. */
enum class TaskState {
    IDLE,
    PREPARING,
    CONFIGURING,
    CLEANING,
    BUILDING,
    CHECKING,
    SIZE_ANALYSIS,
    WAITING_FOR_FLASH_CONFIRM,
    FLASHING,
    MONITORING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    TIMED_OUT,
    SKIPPED,
}

/** Everything a task may touch, captured when the user starts it. Immutable by design. */
data class TaskOperation(
    val definition: TaskDefinition,
    val projectRoot: Path,
    val config: ProjectConfig,
    val device: DeviceDefinition?,
    val profile: Profile,
    val tools: ToolchainSnapshot,
    val serialPort: String? = null,
    val serialBaud: Int? = null,
    val startedAtMillis: Long = System.currentTimeMillis(),
) {
    val taskId: String get() = definition.id
}

/** Immutable summary shown in the explicit flash confirmation. */
data class FlashSummary(
    val taskId: String,
    val taskLabel: String,
    val projectRoot: Path,
    val profile: Profile,
    val device: DeviceDefinition?,
    val config: ProjectConfig,
    val elfPath: String,
    val elfSha256: String,
    val elfBytes: Long,
    val swdSpeedKHz: Int,
    val commandPreview: String,
    val monitorPort: String? = null,
    val monitorBaud: Int? = null,
)

/** Event sink. [onFinished] is called exactly once, after the final state is published. */
interface TaskListener {
    fun onState(state: TaskState, detail: String) {}
    fun onStepStarted(step: PlannedStep) {}
    fun onStepFinished(step: String, result: CommandResult) {}
    fun onOutput(chunk: String) {}
    fun onFlashSummary(summary: FlashSummary) {}
    fun onSizeReport(report: SizeReport) {}
    fun onFinished(report: TaskReport) {}

    companion object {
        val NOOP: TaskListener = object : TaskListener {}
    }
}

class TaskBusyException(message: String) : Exception(message)

internal class CancelledException : Exception("任务已取消")

/** Result of regenerating managed presets before a reconfigure/full-clean task. */
sealed interface PresetPreparation {
    data object Ready : PresetPreparation
    data class Failed(val message: String) : PresetPreparation
}

/** Explicit confirmation payload for deleting one managed build directory. */
data class DeleteSummary(
    val taskId: String,
    val projectRoot: Path,
    val profile: Profile,
    val buildDirectory: Path,
    val ownerKnown: Boolean,
)

sealed interface DeleteOutcome {
    data object Deleted : DeleteOutcome
    data object Skipped : DeleteOutcome
    data class Failed(val message: String) : DeleteOutcome
    data object Cancelled : DeleteOutcome
}
