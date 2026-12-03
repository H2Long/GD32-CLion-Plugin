package io.github.gd32assistant.execution

import io.github.gd32assistant.domain.CommandResult
import io.github.gd32assistant.domain.FirmwareArtifacts
import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.StepResult
import io.github.gd32assistant.domain.TaskReport
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean

enum class TaskState {
    IDLE,
    PREPARING,
    CONFIGURING,
    BUILDING,
    CHECKING,
    WAITING_FOR_FLASH_CONFIRM,
    FLASHING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    TIMED_OUT,
}

interface TaskProgressListener {
    fun onState(state: TaskState, message: String) {}
    fun onStepStarted(step: PlannedStep) {}
    fun onOutput(text: String) {}
    fun onFinished(report: TaskReport) {}

    companion object {
        val NOOP: TaskProgressListener = object : TaskProgressListener {}
    }
}

class TaskBusyException(message: String) : Exception(message)

/**
 * Owns the one-mutating-task-per-project gate and the step order. The UI (panel buttons, menu
 * actions, shortcuts) must all go through this class so a second pipeline can never start.
 */
class TaskCoordinator(
    private val planner: CommandPlanner = CommandPlanner(),
    private val runner: ProcessRunner = DefaultProcessRunner(),
    private val logDirectory: Path,
) {
    private val busy = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    fun isBusy(): Boolean = busy.get()

    fun cancel() {
        cancelRequested.set(true)
    }

    fun runBuild(
        projectRoot: Path,
        profile: Profile,
        tools: ToolchainSnapshot,
        listener: TaskProgressListener = TaskProgressListener.NOOP,
    ): TaskReport = runGuarded("构建 ${profile.displayName}") {
        execute(
            taskName = "构建 ${profile.displayName}",
            steps = planner.planBuild(projectRoot, profile, tools),
            projectRoot = projectRoot,
            profile = profile,
            listener = listener,
            wantArtifacts = true,
        )
    }.also { listener.onFinished(it) }

    fun runCheck(
        projectRoot: Path,
        profile: Profile,
        tools: ToolchainSnapshot,
        listener: TaskProgressListener = TaskProgressListener.NOOP,
    ): TaskReport = runGuarded("无板检查 ${profile.displayName}") {
        execute(
            taskName = "无板检查 ${profile.displayName}",
            steps = planner.planCheck(projectRoot, profile, tools),
            projectRoot = projectRoot,
            profile = profile,
            listener = listener,
            wantArtifacts = true,
        )
    }.also { listener.onFinished(it) }

    /**
     * @param confirmedElfSha256 SHA-256 of the ELF the user confirmed. The freshly built ELF must
     * still match it, otherwise the flash step is not started and the application stays untouched.
     */
    fun runFlash(
        projectRoot: Path,
        profile: Profile,
        tools: ToolchainSnapshot,
        confirmedElfSha256: String,
        listener: TaskProgressListener = TaskProgressListener.NOOP,
    ): TaskReport = runGuarded("烧录 ${profile.displayName}") {
        val steps = planner.planFlash(projectRoot, profile, tools)
        val buildSteps = steps.dropLast(1)
        val report = execute(
            taskName = "烧录 ${profile.displayName}",
            steps = buildSteps,
            projectRoot = projectRoot,
            profile = profile,
            listener = listener,
            wantArtifacts = true,
        )
        if (report.finalOutcome != Outcome.SUCCESS) return@runGuarded report
        val elf = planner.artifacts(projectRoot, profile).elf
        val currentHash = sha256(Path.of(elf))
        if (currentHash != confirmedElfSha256) {
            return@runGuarded report.copy(
                finalOutcome = Outcome.FAILED,
                message = "固件在确认后发生变化（$elf），已中止烧录。请重新确认后重试。",
            )
        }
        listener.onState(TaskState.FLASHING, "烧录中，请勿断开连接")
        val flashStep = steps.last()
        val result = runStep(flashStep, listener)
        val finalReport = report.copy(
            steps = report.steps + StepResult(flashStep.name, result),
            finalOutcome = if (result.succeeded && result.outcome == Outcome.SUCCESS) Outcome.SUCCESS else result.outcome,
            message = if (result.succeeded) "烧录完成并已校验" else "烧录失败，请查看日志",
            artifacts = report.artifacts,
        )
        listener.onFinished(finalReport)
        finalReport
    }

    private inline fun runGuarded(taskName: String, block: () -> TaskReport): TaskReport {
        if (!busy.compareAndSet(false, true)) {
            throw TaskBusyException("$taskName：该工程已有任务正在运行，请等待完成或先取消")
        }
        cancelRequested.set(false)
        return try {
            block()
        } finally {
            busy.set(false)
        }
    }

    private fun execute(
        taskName: String,
        steps: List<PlannedStep>,
        projectRoot: Path,
        profile: Profile,
        listener: TaskProgressListener,
        wantArtifacts: Boolean,
    ): TaskReport {
        val logFile = createLogFile(taskName)
        listener.onState(TaskState.PREPARING, "准备任务：$taskName")
        val results = mutableListOf<StepResult>()
        val skipped = mutableListOf<String>()
        var finalOutcome = Outcome.SUCCESS

        for ((index, step) in steps.withIndex()) {
            if (cancelRequested.get()) {
                finalOutcome = Outcome.CANCELLED
                break
            }
            listener.onState(stateFor(step), step.name)
            if (step.spec == null) {
                skipped += step.skipReason ?: step.name
                listener.onOutput("[跳过] ${step.name}：${step.skipReason ?: ""}\n")
                results += StepResult(
                    step.name,
                    CommandResult(
                        spec = io.github.gd32assistant.domain.CommandSpec(
                            name = step.name,
                            executable = "",
                            args = emptyList(),
                            workingDirectory = projectRoot.toString(),
                        ),
                        exitCode = null,
                        outcome = Outcome.SKIPPED,
                        startedAtMillis = System.currentTimeMillis(),
                        durationMillis = 0,
                        logPath = logFile.toString(),
                    ),
                    note = step.skipReason ?: "",
                )
                continue
            }
            listener.onStepStarted(step)
            val result = runStep(step, listener)
            results += StepResult(step.name, result)
            if (result.outcome != Outcome.SUCCESS) {
                finalOutcome = when (result.outcome) {
                    Outcome.CANCELLED -> Outcome.CANCELLED
                    Outcome.TIMED_OUT -> Outcome.TIMED_OUT
                    else -> Outcome.FAILED
                }
                break
            }
        }

        var artifacts: FirmwareArtifacts? = null
        var message = when (finalOutcome) {
            Outcome.SUCCESS -> "完成"
            Outcome.CANCELLED -> "已取消"
            Outcome.TIMED_OUT -> "超时"
            else -> "失败"
        }
        if (finalOutcome == Outcome.SUCCESS && wantArtifacts) {
            val candidate = planner.artifacts(projectRoot, profile)
            val missingArtifacts = listOf(candidate.elf, candidate.hex, candidate.bin, candidate.map)
                .filterNot { Files.isRegularFile(Path.of(it)) }
            if (missingArtifacts.isNotEmpty()) {
                finalOutcome = Outcome.FAILED
                message = "构建步骤返回成功，但缺少产物：${missingArtifacts.joinToString(", ")}"
            } else {
                artifacts = candidate
                message = if (skipped.isEmpty()) {
                    "完成：${candidate.elf}"
                } else {
                    "固件检查通过；${skipped.joinToString("；")}"
                }
            }
        }
        listener.onState(
            when (finalOutcome) {
                Outcome.SUCCESS -> TaskState.SUCCEEDED
                Outcome.CANCELLED -> TaskState.CANCELLED
                Outcome.TIMED_OUT -> TaskState.TIMED_OUT
                else -> TaskState.FAILED
            },
            message,
        )
        return TaskReport(
            taskName = taskName,
            steps = results,
            finalOutcome = finalOutcome,
            artifacts = artifacts,
            skippedChecks = skipped,
            message = message,
        )
    }

    private fun runStep(step: PlannedStep, listener: TaskProgressListener): CommandResult {
        val spec = step.spec ?: error("skipped step must not be executed")
        val logFile = createLogFile(spec.name)
        return runner.run(
            spec = spec,
            logFile = logFile,
            onOutput = listener::onOutput,
            isCancelled = { cancelRequested.get() },
        )
    }

    private fun stateFor(step: PlannedStep): TaskState {
        val name = step.name
        return when {
            name.startsWith("配置") -> TaskState.CONFIGURING
            name.startsWith("构建") -> TaskState.BUILDING
            name.startsWith("烧录") -> TaskState.FLASHING
            else -> TaskState.CHECKING
        }
    }

    private fun createLogFile(taskName: String): Path {
        Files.createDirectories(logDirectory)
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"))
        val safe = taskName.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").take(60)
        return logDirectory.resolve("$stamp-$safe.log")
    }

    companion object {
        fun sha256(path: Path): String {
            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
