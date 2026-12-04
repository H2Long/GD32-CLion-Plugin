package io.github.gd32assistant.execution

import io.github.gd32assistant.domain.CommandResult
import io.github.gd32assistant.domain.CommandSpec
import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.StepResult
import io.github.gd32assistant.domain.TaskReport
import io.github.gd32assistant.analysis.FirmwareSizeAnalyzer
import io.github.gd32assistant.analysis.SizeReport
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.ProjectConfigStore
import io.github.gd32assistant.tasks.ExecutorKey
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the one-operation-per-project gate, step ordering, immutable operation snapshots and the
 * single terminal event. UI code never starts a second pipeline: the project service delegates
 * every tree/menu/toolbar action here.
 *
 * Guarantees:
 * - a second mutating call while a task (including an open flash confirmation) is running throws
 *   [TaskBusyException];
 * - [TaskListener.onFinished] runs exactly once with the terminal report;
 * - a cancelled flash confirmation is [Outcome.CANCELLED] and never returns success;
 * - configure/clean may succeed without an ELF; only tasks declaring [TaskDefinition.producesFirmware]
 *   verify artifacts;
 * - sub-step success never emits a terminal success.
 */
class TaskCoordinator(
    private val planner: CommandPlanner = CommandPlanner(),
    private val runner: ProcessRunner = DefaultProcessRunner(),
    private val logDirectory: Path,
    private val saveAll: () -> Unit = {},
    private val preparePresets: (TaskOperation) -> PresetPreparation = { PresetPreparation.Ready },
    private val deleteManagedBuild: DeleteManagedBuildOperation = DeleteManagedBuildOperation(planner),
    private val sizeAnalyzer: FirmwareSizeAnalyzer = FirmwareSizeAnalyzer(runner),
) {
    private val busy = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)

    @Volatile
    private var currentTaskId: String? = null

    @Volatile
    private var cancellationSource: () -> Boolean = { false }

    fun isBusy(): Boolean = busy.get()

    fun currentTaskId(): String? = currentTaskId

    fun cancel() {
        cancelRequested.set(true)
    }

    fun run(
        operation: TaskOperation,
        listener: TaskListener = TaskListener.NOOP,
        confirmFlash: (FlashSummary) -> Boolean = { false },
        confirmDelete: (DeleteSummary) -> Boolean = { false },
        isCancelled: () -> Boolean = { false },
    ): TaskReport {
        if (!busy.compareAndSet(false, true)) {
            throw TaskBusyException("${operation.definition.label}：该工程已有任务正在运行，请等待完成或先取消")
        }
        currentTaskId = operation.taskId
        cancelRequested.set(false)
        cancellationSource = isCancelled
        var report: TaskReport? = null
        try {
            report = try {
                if (isCancellationRequested()) cancelledReport(operation, "已取消")
                else execute(operation, listener, confirmFlash, confirmDelete)
            } catch (e: CancelledException) {
                cancelledReport(operation, e.message ?: "已取消")
            } catch (e: Throwable) {
                failedReport(operation, e)
            }
        } finally {
            val terminal = report ?: failedReport(operation, IllegalStateException("任务异常结束"))
            cancellationSource = { false }
            busy.set(false)
            currentTaskId = null
            runCatching { listener.onState(terminalState(terminal.finalOutcome), terminal.message) }
            runCatching { listener.onFinished(terminal) }
            report = terminal
        }
        return report!!
    }

    private fun execute(
        operation: TaskOperation,
        listener: TaskListener,
        confirmFlash: (FlashSummary) -> Boolean,
        confirmDelete: (DeleteSummary) -> Boolean,
    ): TaskReport {
        return when (operation.definition.executorKey) {
            ExecutorKey.BUILD -> {
                saveDocuments()
                finishWithArtifactCheck(
                    operation,
                    runSteps(operation, "构建 ${operation.profile.displayName}", planner.planBuild(
                        operation.projectRoot, operation.profile, operation.tools,
                    ), listener, wantArtifacts = true),
                    configureHappened = true,
                )
            }

            ExecutorKey.CHECK -> {
                saveDocuments()
                finishWithArtifactCheck(
                    operation,
                    runSteps(operation, "无板检查 ${operation.profile.displayName}", planner.planCheck(
                        operation.projectRoot, operation.profile, operation.tools,
                    ), listener, wantArtifacts = true),
                    configureHappened = true,
                )
            }

            ExecutorKey.CONFIGURE -> {
                val report = runSteps(
                    operation,
                    "配置 ${operation.profile.displayName}",
                    planner.planConfigure(operation.projectRoot, operation.profile, operation.tools),
                    listener,
                    wantArtifacts = false,
                )
                if (report.finalOutcome == Outcome.SUCCESS) {
                    deleteManagedBuild.markOwner(operation.projectRoot, operation.profile)
                }
                report
            }

            ExecutorKey.RECONFIGURE -> {
                when (val prep = preparePresets(operation)) {
                    is PresetPreparation.Failed -> failedReport(operation, IllegalStateException(prep.message))
                    PresetPreparation.Ready -> {
                        val report = runSteps(
                            operation,
                            "重新配置 ${operation.profile.displayName}",
                            planner.planConfigure(operation.projectRoot, operation.profile, operation.tools),
                            listener,
                            wantArtifacts = false,
                        )
                        if (report.finalOutcome == Outcome.SUCCESS) {
                            deleteManagedBuild.markOwner(operation.projectRoot, operation.profile)
                        }
                        report
                    }
                    else -> failedReport(operation, IllegalStateException("未知的预设准备结果"))
                }
            }

            ExecutorKey.REBUILD -> {
                saveDocuments()
                finishWithArtifactCheck(
                    operation,
                    runSteps(
                        operation,
                        "重新构建 ${operation.profile.displayName}",
                        planner.planRebuild(operation.projectRoot, operation.profile, operation.tools),
                        listener,
                        wantArtifacts = true,
                    ),
                    configureHappened = true,
                )
            }

            ExecutorKey.CLEAN -> {
                val report = runSteps(
                    operation,
                    "清理 ${operation.profile.displayName}",
                    planner.planClean(operation.projectRoot, operation.profile, operation.tools),
                    listener,
                    wantArtifacts = false,
                )
                if (report.finalOutcome == Outcome.SUCCESS && report.steps.all { it.result.outcome == Outcome.SKIPPED }) {
                    report.copy(finalOutcome = Outcome.SKIPPED, message = "无需清理：构建目录没有 CMakeCache")
                } else {
                    report
                }
            }

            ExecutorKey.FULL_CLEAN -> fullClean(operation, listener, confirmDelete)

            ExecutorKey.SIZE -> analyzeSize(operation, listener, buildFirst = false)

            ExecutorKey.SIZE_BUILD -> analyzeSize(operation, listener, buildFirst = true)

            ExecutorKey.FLASH -> flash(operation, listener, confirmFlash, includeMonitor = false)

            ExecutorKey.FLASH_MONITOR -> flash(operation, listener, confirmFlash, includeMonitor = true)

            else -> failedReport(
                operation,
                UnsupportedOperationException("${operation.definition.label} 由 UI 层调度，不经过命令执行器"),
            )
        }
    }

    private fun analyzeSize(operation: TaskOperation, listener: TaskListener, buildFirst: Boolean): TaskReport {
        if (buildFirst) {
            saveDocuments()
            val build = finishWithArtifactCheck(
                operation,
                runSteps(
                    operation,
                    "构建并分析大小 ${operation.profile.displayName}",
                    planner.planBuild(operation.projectRoot, operation.profile, operation.tools),
                    listener,
                    wantArtifacts = true,
                ),
                configureHappened = true,
            )
            if (build.finalOutcome != Outcome.SUCCESS) return build
        }
        val elf = Path.of(planner.artifacts(operation.projectRoot, operation.profile).elf)
        if (!Files.isRegularFile(elf)) {
            return failedReport(
                operation,
                IllegalStateException("当前构建类型没有 ELF；请先构建或使用“构建并分析大小”"),
            )
        }
        listener.onState(TaskState.SIZE_ANALYSIS, "分析 ${elf.fileName}")
        val result = sizeAnalyzer.analyze(elf, operation.tools, operation.device, ::isCancellationRequested)
        if (isCancellationRequested()) return cancelledReport(operation, "已取消大小分析")
        val report = result.report
            ?: return failedReport(operation, IllegalStateException(result.error ?: "大小分析失败"))
        listener.onSizeReport(report)
        listener.onOutput(report.format())
        return TaskReport(
            taskName = operation.definition.label,
            steps = emptyList(),
            finalOutcome = Outcome.SUCCESS,
            message = "Flash ${report.flashUsed}/${report.flashTotal} B · RAM ${report.ramStatic}+${report.stackReservation} B",
        )
    }

    private fun fullClean(
        operation: TaskOperation,
        listener: TaskListener,
        confirmDelete: (DeleteSummary) -> Boolean,
    ): TaskReport {
        val inspection = deleteManagedBuild.inspect(operation.projectRoot, operation.profile)
        if (inspection.reason != null && inspection.reason.contains("不能证明")) {
            return failedReport(operation, IllegalStateException(inspection.reason))
        }
        val summary = DeleteSummary(
            taskId = operation.taskId,
            projectRoot = operation.projectRoot,
            profile = operation.profile,
            buildDirectory = inspection.buildDirectory,
            ownerKnown = inspection.ownerKnown,
        )
        listener.onState(TaskState.CLEANING, "等待确认删除受管构建目录")
        if (!confirmDelete(summary) || isCancellationRequested()) {
            return cancelledReport(operation, "已取消清除构建目录，未删除任何文件")
        }
        if (isCancellationRequested()) return cancelledReport(operation, "已取消")
        listener.onState(TaskState.CLEANING, "删除 ${summary.buildDirectory}")
        return when (val outcome = deleteManagedBuild.delete(operation.projectRoot, operation.profile)) {
            DeleteOutcome.Deleted -> {
                val prep = preparePresets(operation)
                if (prep is PresetPreparation.Failed) {
                    failedReport(operation, IllegalStateException(prep.message))
                } else {
                    val configure = runSteps(
                        operation,
                        "清除并重新配置 ${operation.profile.displayName}",
                        planner.planConfigure(operation.projectRoot, operation.profile, operation.tools),
                        listener,
                        wantArtifacts = false,
                    )
                    if (configure.finalOutcome == Outcome.SUCCESS) {
                        deleteManagedBuild.markOwner(operation.projectRoot, operation.profile)
                    }
                    configure.copy(
                        message = if (configure.finalOutcome == Outcome.SUCCESS) {
                            "构建目录已清除并重新配置"
                        } else {
                            configure.message
                        },
                    )
                }
            }

            DeleteOutcome.Skipped -> TaskReport(
                taskName = "清除并重新配置 ${operation.profile.displayName}",
                steps = emptyList(),
                finalOutcome = Outcome.SKIPPED,
                message = "无需清除：构建目录不存在",
            )

            DeleteOutcome.Cancelled -> cancelledReport(operation, "已取消")
            is DeleteOutcome.Failed -> failedReport(operation, IllegalStateException(outcome.message))
            else -> failedReport(operation, IllegalStateException("未知的删除结果"))
        }
    }

    private fun flash(
        operation: TaskOperation,
        listener: TaskListener,
        confirmFlash: (FlashSummary) -> Boolean,
        includeMonitor: Boolean,
    ): TaskReport {
        saveDocuments()
        val steps = planner.planFlash(operation.projectRoot, operation.profile, operation.tools)
        val buildSteps = steps.dropLast(1)
        val flashStep = steps.last()
        val buildReport = finishWithArtifactCheck(
            operation,
            runSteps(
                operation,
                "准备烧录 ${operation.profile.displayName}",
                buildSteps,
                listener,
                wantArtifacts = true,
            ),
            configureHappened = true,
        )
        if (buildReport.finalOutcome != Outcome.SUCCESS) return buildReport

        val artifacts = buildReport.artifacts ?: return failedReport(operation, IllegalStateException("构建未返回固件产物"))
        val elf = Path.of(artifacts.elf)
        val hash = sha256(elf)
        val summary = FlashSummary(
            taskId = operation.taskId,
            taskLabel = if (includeMonitor) "烧录后打开串口监视" else "烧录并校验",
            projectRoot = operation.projectRoot,
            profile = operation.profile,
            device = operation.device,
            config = operation.config,
            elfPath = artifacts.elf,
            elfSha256 = hash,
            elfBytes = runCatching { Files.size(elf) }.getOrDefault(0L),
            swdSpeedKHz = operation.device?.openocd?.adapterSpeedKHz ?: 1000,
            commandPreview = "${flashStep.spec?.executable.orEmpty()} --build ${planner.buildDirectory(
                operation.projectRoot, operation.profile,
            )} --target flash",
            monitorPort = if (includeMonitor) operation.serialPort else null,
            monitorBaud = if (includeMonitor) operation.serialBaud else null,
        )
        listener.onFlashSummary(summary)
        listener.onState(TaskState.WAITING_FOR_FLASH_CONFIRM, "等待烧录确认（任务门禁保持占用）")
        val approved = runCatching { confirmFlash(summary) }.getOrDefault(false)
        if (!approved || isCancellationRequested()) {
            return buildReport.copy(
                finalOutcome = Outcome.CANCELLED,
                message = "已取消烧录确认；未连接调试探针，Flash 未写入",
            )
        }
        if (isCancellationRequested()) {
            return buildReport.copy(finalOutcome = Outcome.CANCELLED, message = "已取消烧录；Flash 未写入")
        }
        if (sha256(elf) != hash) {
            return buildReport.copy(
                finalOutcome = Outcome.FAILED,
                message = "固件在确认后发生变化（${artifacts.elf}），已中止烧录。请重新确认后重试。",
            )
        }

        listener.onState(TaskState.FLASHING, "烧录中，请勿断开连接")
        val logFile = createLogFile("烧录 ${operation.profile.displayName}")
        val flashResult = executeStep(operation, flashStep, listener, logFile)
        val report = buildReport.copy(
            steps = buildReport.steps + StepResult(flashStep.name, flashResult),
            finalOutcome = when (flashResult.outcome) {
                Outcome.SUCCESS -> Outcome.SUCCESS
                Outcome.CANCELLED -> Outcome.CANCELLED
                Outcome.TIMED_OUT -> Outcome.TIMED_OUT
                else -> Outcome.FAILED
            },
            message = when (flashResult.outcome) {
                Outcome.SUCCESS -> if (includeMonitor) "烧录成功并已校验；即将打开串口监视" else "烧录完成并已校验"
                Outcome.CANCELLED -> "烧录已取消"
                Outcome.TIMED_OUT -> "烧录超时"
                else -> "烧录失败，请查看日志"
            },
        )
        return report
    }

    private fun finishWithArtifactCheck(
        operation: TaskOperation,
        report: TaskReport,
        configureHappened: Boolean,
    ): TaskReport {
        if (report.finalOutcome != Outcome.SUCCESS) return report
        if (configureHappened) {
            deleteManagedBuild.markOwner(operation.projectRoot, operation.profile)
        }
        if (!operation.definition.producesFirmware) return report
        val candidate = planner.artifacts(operation.projectRoot, operation.profile)
        val missing = listOf(candidate.elf, candidate.hex, candidate.bin, candidate.map)
            .filterNot { Files.isRegularFile(Path.of(it)) }
        return if (missing.isNotEmpty()) {
            report.copy(
                finalOutcome = Outcome.FAILED,
                artifacts = null,
                message = "构建步骤返回成功，但缺少产物：${missing.joinToString(", ")}",
            )
        } else {
            val successText = if (operation.definition.executorKey == ExecutorKey.CHECK) "固件检查通过" else "固件构建成功"
            report.copy(
                artifacts = candidate,
                message = if (report.steps.any { it.result.outcome == Outcome.SKIPPED }) {
                    "$successText；${report.skippedChecks.joinToString("；")}"
                } else if (operation.definition.executorKey == ExecutorKey.CHECK) {
                    successText
                } else {
                    "完成：${candidate.elf}"
                },
            )
        }
    }

    private fun runSteps(
        operation: TaskOperation,
        taskName: String,
        steps: List<PlannedStep>,
        listener: TaskListener,
        wantArtifacts: Boolean,
    ): TaskReport {
        val logFile = createLogFile(taskName)
        listener.onState(TaskState.PREPARING, "准备任务：$taskName")
        val results = mutableListOf<StepResult>()
        val skipped = mutableListOf<String>()
        var outcome = Outcome.SUCCESS

        for (step in steps) {
            if (isCancellationRequested()) {
                outcome = Outcome.CANCELLED
                break
            }
            listener.onState(stateFor(step), step.name)
            if (step.spec == null) {
                val reason = step.skipReason ?: step.name
                skipped += reason
                listener.onOutput("[跳过] ${step.name}：$reason\n")
                results += StepResult(
                    step.name,
                    CommandResult(
                        spec = CommandSpec(step.name, "", emptyList(), operation.projectRoot.toString()),
                        exitCode = null,
                        outcome = Outcome.SKIPPED,
                        startedAtMillis = System.currentTimeMillis(),
                        durationMillis = 0,
                        logPath = logFile.toString(),
                    ),
                    note = reason,
                )
                continue
            }
            listener.onStepStarted(step)
            val result = executeStep(operation, step, listener, logFile)
            listener.onStepFinished(step.name, result)
            results += StepResult(step.name, result)
            if (result.outcome != Outcome.SUCCESS) {
                outcome = when (result.outcome) {
                    Outcome.CANCELLED -> Outcome.CANCELLED
                    Outcome.TIMED_OUT -> Outcome.TIMED_OUT
                    else -> Outcome.FAILED
                }
                break
            }
        }

        val message = when (outcome) {
            Outcome.SUCCESS -> if (skipped.isEmpty()) "完成" else "完成；${skipped.joinToString("；")}"
            Outcome.CANCELLED -> "已取消"
            Outcome.TIMED_OUT -> "超时"
            else -> "失败"
        }
        val artifacts = if (outcome == Outcome.SUCCESS && wantArtifacts) {
            planner.artifacts(operation.projectRoot, operation.profile)
        } else {
            null
        }
        return TaskReport(
            taskName = taskName,
            steps = results,
            finalOutcome = outcome,
            artifacts = artifacts,
            skippedChecks = skipped,
            message = message,
        )
    }

    /** Compatibility entry used by the real-toolchain integration tests. */
    fun runBuild(
        projectRoot: Path,
        profile: Profile,
        tools: io.github.gd32assistant.tools.ToolchainSnapshot,
        listener: TaskListener = TaskListener.NOOP,
    ): TaskReport = run(compatOperation("build", projectRoot, profile, tools), listener)

    /** Compatibility entry used by the real-toolchain integration tests. */
    fun runCheck(
        projectRoot: Path,
        profile: Profile,
        tools: io.github.gd32assistant.tools.ToolchainSnapshot,
        listener: TaskListener = TaskListener.NOOP,
    ): TaskReport = run(compatOperation("check", projectRoot, profile, tools), listener)

    private fun compatOperation(
        taskId: String,
        projectRoot: Path,
        profile: Profile,
        tools: io.github.gd32assistant.tools.ToolchainSnapshot,
    ): TaskOperation {
        val loaded = ProjectConfigStore().load(projectRoot)
        val config = (loaded as? ProjectConfigStore.LoadResult.Success)?.config
            ?: io.github.gd32assistant.domain.ProjectConfig(
                templateId = "gd32f303cc-v1",
                deviceId = "gd32f303cct6",
                clockId = io.github.gd32assistant.domain.ClockId.IRC8M,
                probeId = io.github.gd32assistant.domain.ProbeId.STLINK,
            )
        val device = DeviceRepository.fromResources().get(config.deviceId)
        return TaskOperation(
            definition = io.github.gd32assistant.tasks.TaskRegistry.require(taskId),
            projectRoot = projectRoot,
            config = config,
            device = device,
            profile = profile,
            tools = tools,
        )
    }

    private fun executeStep(
        operation: TaskOperation,
        step: PlannedStep,
        listener: TaskListener,
        logFile: Path,
    ): CommandResult {
        val spec = step.spec ?: error("skipped step must not be executed")
        return runner.run(
            spec = spec,
            logFile = logFile,
            onOutput = listener::onOutput,
            isCancelled = ::isCancellationRequested,
        )
    }

    private fun isCancellationRequested(): Boolean = cancelRequested.get() || cancellationSource()

    private fun stateFor(step: PlannedStep): TaskState {
        val name = step.name
        return when {
            name.startsWith("配置") -> TaskState.CONFIGURING
            name.startsWith("构建") -> TaskState.BUILDING
            name.startsWith("烧录") -> TaskState.FLASHING
            name.startsWith("清理") -> TaskState.CLEANING
            name.startsWith("重新配置") -> TaskState.CONFIGURING
            else -> TaskState.CHECKING
        }
    }

    private fun saveDocuments() {
        try {
            saveAll()
        } catch (e: Throwable) {
            throw IllegalStateException("保存编辑器文档失败：${e.message}", e)
        }
    }

    private fun createLogFile(taskName: String): Path {
        Files.createDirectories(logDirectory)
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"))
        val safe = taskName.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").take(60)
        return logDirectory.resolve("$stamp-$safe.log")
    }

    private fun failedReport(operation: TaskOperation, error: Throwable): TaskReport {
        val message = when (error) {
            is io.github.gd32assistant.domain.ValidationException ->
                error.issues.joinToString("；") { it.toString() }

            else -> error.message ?: error.javaClass.simpleName
        }
        return TaskReport(
            taskName = operation.definition.label,
            steps = emptyList(),
            finalOutcome = Outcome.FAILED,
            message = message,
        )
    }

    private fun cancelledReport(operation: TaskOperation, message: String): TaskReport = TaskReport(
        taskName = operation.definition.label,
        steps = emptyList(),
        finalOutcome = Outcome.CANCELLED,
        message = message,
    )

    private fun terminalState(outcome: Outcome): TaskState = when (outcome) {
        Outcome.SUCCESS -> TaskState.SUCCEEDED
        Outcome.CANCELLED -> TaskState.CANCELLED
        Outcome.TIMED_OUT -> TaskState.TIMED_OUT
        Outcome.SKIPPED -> TaskState.SKIPPED
        Outcome.FAILED -> TaskState.FAILED
        else -> TaskState.FAILED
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
