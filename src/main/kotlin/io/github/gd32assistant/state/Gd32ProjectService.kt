package io.github.gd32assistant.state

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import io.github.gd32assistant.analysis.SizeReport
import io.github.gd32assistant.domain.DeviceDefinition
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.domain.ProjectConfigStore
import io.github.gd32assistant.domain.ProjectDetector
import io.github.gd32assistant.domain.TaskReport
import io.github.gd32assistant.execution.CommandPlanner
import io.github.gd32assistant.execution.DeleteManagedBuildOperation
import io.github.gd32assistant.execution.DeleteSummary
import io.github.gd32assistant.execution.FlashSummary
import io.github.gd32assistant.execution.PresetPreparation
import io.github.gd32assistant.execution.TaskCoordinator
import io.github.gd32assistant.execution.TaskListener
import io.github.gd32assistant.execution.TaskOperation
import io.github.gd32assistant.execution.TaskState
import io.github.gd32assistant.ide.Gd32Notifications
import io.github.gd32assistant.ide.TextDialog
import io.github.gd32assistant.serial.JSerialCommTransport
import io.github.gd32assistant.serial.LineEnding
import io.github.gd32assistant.serial.SerialMonitor
import io.github.gd32assistant.serial.SerialSettings
import io.github.gd32assistant.serial.SerialState
import io.github.gd32assistant.tasks.Availability
import io.github.gd32assistant.tasks.ExecutorKey
import io.github.gd32assistant.tasks.TaskAvailability
import io.github.gd32assistant.tasks.TaskDefinition
import io.github.gd32assistant.tasks.TaskRegistry
import io.github.gd32assistant.template.PresetManager
import io.github.gd32assistant.tools.ToolchainSettings
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The single execution authority for one project. It owns the only [TaskCoordinator], the
 * immutable snapshot published to all pages, the output store and the local settings. Tree, menu,
 * toolbar and keyboard handlers all ask this service; no page creates its own coordinator.
 */
class Gd32ProjectService(private val project: Project) : Disposable {

    companion object {
        fun getInstance(project: Project): Gd32ProjectService = project.service<Gd32ProjectService>()
    }

    private val detector = ProjectDetector(DeviceRepository.fromResources())
    private val planner = CommandPlanner()
    private val configStore = ProjectConfigStore()
    private val presetManager = PresetManager()
    private val localSettings: Gd32LocalSettings = project.service<Gd32LocalSettings>()
    private val logDirectory: Path = (project.basePath?.let { Path.of(it) }
        ?: Path.of(System.getProperty("java.io.tmpdir", "/tmp")))
        .resolve(".gd32/logs")

    private val coordinator = TaskCoordinator(
        planner = planner,
        logDirectory = logDirectory,
        saveAll = {
            // Save All must run on the EDT *inside* a write-intent read action. Calling it from the
            // coordinator's background thread (or on the EDT without write intent) deadlocks or
            // throws on CLion 262. The worker waits for the EDT only for this short save phase.
            com.intellij.openapi.application.ApplicationManager.getApplication().invokeAndWait {
                com.intellij.openapi.application.WriteIntentReadAction.run {
                    com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().saveAllDocuments()
                }
            }
        },
        preparePresets = { operation -> preparePresets(operation) },
        deleteManagedBuild = DeleteManagedBuildOperation(planner),
    )

    val outputStore = OutputStore()

    val serialMonitor = SerialMonitor(JSerialCommTransport(), logDirectory).also { monitor ->
        monitor.addSnapshotListener(this) { serial ->
            serialOpen = serial.state == SerialState.OPEN
            publish()
        }
    }

    /** Registered by SettingsPage/ProjectConfigPage while they hold unapplied edits. */
    private val draftGuards = CopyOnWriteArrayList<DraftGuard>()

    fun registerDraftGuard(guard: DraftGuard) {
        draftGuards += guard
    }

    fun unregisterDraftGuard(guard: DraftGuard) {
        draftGuards -= guard
    }

    fun dirtyDraftGuards(): List<DraftGuard> = draftGuards.filter { it.isDirty() }

    private val listeners = CopyOnWriteArrayList<(ProjectSnapshot) -> Unit>()
    private val publishScheduled = AtomicBoolean(false)

    @Volatile
    private var taskCancellation: AtomicBoolean? = null

    @Volatile
    private var detection: ProjectDetector.Detection =
        ProjectDetector.Detection.Unsupported("尚未检测项目")

    @Volatile
    private var config: ProjectConfig? = null

    @Volatile
    private var device: DeviceDefinition? = null

    @Volatile
    private var tools: ToolchainSnapshot = ToolchainSettings.getInstance().snapshot()

    @Volatile
    private var runtime: TaskRuntime = TaskRuntime.IDLE

    @Volatile
    private var artifact: ArtifactState? = null

    @Volatile
    private var lastReport: TaskReport? = null

    @Volatile
    private var lastLogPath: String? = null

    @Volatile
    private var lastSizeReport: SizeReport? = null

    @Volatile
    private var needsReconfigure: Boolean = false

    @Volatile
    private var lastBuildProfile: Profile? = null

    @Volatile
    private var artifactStale: Boolean = false

    @Volatile
    private var serialOpen: Boolean = false

    fun snapshot(): ProjectSnapshot = ProjectSnapshot(
        detection = detection,
        config = config,
        device = device,
        tools = tools,
        profile = localSettings.profile(),
        runtime = runtime,
        artifact = artifact,
        serialOpen = serialOpen,
        lastReport = lastReport,
        lastLogPath = lastLogPath,
        needsReconfigure = needsReconfigure,
    )

    fun addListener(parent: Disposable, listener: (ProjectSnapshot) -> Unit) {
        listeners += listener
        Disposer.register(parent) { listeners -= listener }
        listener(snapshot())
    }

    /** Re-reads saved config, tools and artifacts. Never changes the runtime state or a draft. */
    fun refresh() {
        if (project.isDisposed) return
        tools = ToolchainSettings.getInstance().snapshot()
        val root = project.basePath?.let { Path.of(it) }
        var newConfig: ProjectConfig? = null
        var newDevice: DeviceDefinition? = null
        val newDetection = if (root == null) {
            ProjectDetector.Detection.Unsupported("没有打开的工程目录")
        } else {
            detector.detect(root)
        }
        if (newDetection is ProjectDetector.Detection.Supported) {
            newConfig = newDetection.config
            newDevice = newDetection.device
        }
        detection = newDetection
        config = newConfig
        device = newDevice
        if (studioArtifactAllowed()) {
            artifact = computeArtifact(root, localSettings.profile())
        } else {
            artifact = null
        }
        publish()
    }

    fun markNeedsReconfigure() {
        needsReconfigure = true
        artifactStale = true
        artifact = artifact?.copy(stale = true)
        publish()
    }

    private fun studioArtifactAllowed(): Boolean =
        detection is ProjectDetector.Detection.Supported && project.basePath != null

    fun setProfile(profile: Profile) {
        localSettings.setProfile(profile)
        artifact = if (studioArtifactAllowed()) computeArtifact(project.basePath?.let { Path.of(it) }, profile) else null
        publish()
    }

    fun setSerialOpen(open: Boolean) {
        serialOpen = open
        publish()
    }

    fun getLocalSerialPort(): String = localSettings.serialPort()
    fun getLocalBaud(): Int = localSettings.baudRate()
    fun getLocalHexDisplay(): Boolean = localSettings.getState().hexDisplay
    fun getLocalTimestamps(): Boolean = localSettings.getState().showTimestamps
    fun getLocalEncoding(): String = localSettings.getState().textEncoding

    fun applyLocalSettings(
        profile: Profile,
        port: String,
        baud: Int,
        hex: Boolean,
        timestamps: Boolean,
        encoding: String,
    ) {
        localSettings.setProfile(profile)
        localSettings.setSerialPort(port)
        localSettings.setBaudRate(baud)
        localSettings.getState().hexDisplay = hex
        localSettings.getState().showTimestamps = timestamps
        localSettings.getState().textEncoding = encoding
        artifact = if (studioArtifactAllowed()) computeArtifact(project.basePath?.let { Path.of(it) }, profile) else null
        publish()
    }

    fun availability(definition: TaskDefinition): Availability = TaskAvailability.evaluate(definition, snapshot())

    /**
     * Starts one command task. UI-only tasks are dispatched by the IDE layer before this method.
     * Returns false (and emits no task) when the task is disabled.
     */
    fun runTask(definition: TaskDefinition): Boolean {
        if (project.isDisposed) return false
        if (runtime.busy) {
            Gd32Notifications.warn(project, "GD32 Assistant", "已有任务正在运行：${runtime.currentLabel ?: ""}")
            return false
        }
        val availability = availability(definition)
        if (availability is Availability.Disabled) {
            Gd32Notifications.warn(project, "GD32 Assistant", availability.reason)
            return false
        }
        val supported = detection as? ProjectDetector.Detection.Supported ?: run {
            Gd32Notifications.warn(project, "GD32 Assistant", "当前项目不是 GD32 工程")
            return false
        }
        if (definition.executorKey == ExecutorKey.FLASH || definition.executorKey == ExecutorKey.FLASH_MONITOR) {
            if (serialMonitor.snapshot().open) {
                val stop = ApplicationManager.getApplication().let { app ->
                    var answer = false
                    val runnable = Runnable {
                        answer = Messages.showYesNoDialog(
                            project,
                            "串口监视正在运行（${serialMonitor.snapshot().settings.port}）。\n\n" +
                                "烧录需要独占设备，必须先停止监视。确认停止监视并继续烧录？",
                            "烧录前停止串口监视",
                            "停止监视并烧录",
                            "取消",
                            Messages.getWarningIcon(),
                        ) == Messages.YES
                    }
                    if (app.isDispatchThread) runnable.run() else app.invokeAndWait(runnable)
                    answer
                }
                if (!stop) return false
                stopSerial()
            }
        }
        val operation = TaskOperation(
            definition = definition,
            projectRoot = supported.projectRoot,
            config = supported.config,
            device = supported.device,
            profile = localSettings.profile(),
            tools = tools,
            serialPort = if (definition.executorKey == ExecutorKey.FLASH_MONITOR) localSettings.serialPort() else null,
            serialBaud = if (definition.executorKey == ExecutorKey.FLASH_MONITOR) localSettings.baudRate() else null,
        )
        runtime = TaskRuntime(
            busy = true,
            currentTaskId = definition.id,
            currentLabel = definition.label,
            state = TaskState.PREPARING,
            detail = "准备：${definition.label}",
            canCancel = true,
            operationProfile = operation.profile,
            startedAtMillis = operation.startedAtMillis,
            effects = definition.effects,
        )
        publish()
        val listener = ServiceTaskListener(definition, operation)
        val cancellation = AtomicBoolean(false)
        val started = AtomicBoolean(false)
        taskCancellation = cancellation
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, definition.label, true) {
            override fun run(indicator: ProgressIndicator) {
                started.set(true)
                coordinator.run(
                    operation = operation,
                    listener = listener,
                    confirmFlash = { summary -> confirmFlash(summary) },
                    confirmDelete = { summary -> confirmDelete(summary) },
                    isCancelled = { cancellation.get() || indicator.isCanceled || project.isDisposed },
                )
            }

            override fun onCancel() {
                // onCancel runs after run() returns, or instead of run() for a queued task.
                // Never let a late callback cancel the next operation or overwrite its result.
                if (taskCancellation !== cancellation) return
                cancellation.set(true)
                if (!started.get()) {
                    listener.onFinished(TaskReport(definition.label, emptyList(), Outcome.CANCELLED, message = "已取消"))
                }
            }

            override fun onThrowable(error: Throwable) {
                if (taskCancellation === cancellation) {
                    listener.onFinished(TaskReport(definition.label, emptyList(), Outcome.FAILED,
                        message = error.message ?: error.javaClass.simpleName))
                }
            }
        })
        return true
    }

    fun cancelTask() {
        if (!runtime.busy) return
        taskCancellation?.set(true)
        coordinator.cancel()
        runtime = runtime.copy(detail = "正在取消…", canCancel = false)
        publish()
    }

    fun isBusy(): Boolean = coordinator.isBusy()

    private inner class ServiceTaskListener(
        private val definition: TaskDefinition,
        private val operation: TaskOperation,
    ) : TaskListener {
        override fun onState(state: TaskState, detail: String) {
            runtime = runtime.copy(
                state = state,
                detail = detail.ifBlank { state.name },
                canCancel = state !in TERMINAL && state != TaskState.WAITING_FOR_FLASH_CONFIRM,
            )
            publish()
        }

        override fun onOutput(chunk: String) {
            outputStore.append(OutputKind.COMMAND, chunk)
        }

        override fun onSizeReport(report: SizeReport) {
            lastSizeReport = report
            outputStore.append(OutputKind.SYSTEM, "\n" + report.format() + "\n")
        }

        override fun onFlashSummary(summary: FlashSummary) {
            outputStore.append(
                OutputKind.SYSTEM,
                "\n[确认] 烧录 ${summary.profile.displayName} · ${summary.device?.displayName ?: ""}\n" +
                    "  ELF: ${summary.elfPath}\n  SHA-256: ${summary.elfSha256}\n" +
                    "  探针: ${summary.config.probeId.displayName} · SWD ${summary.swdSpeedKHz} kHz\n",
            )
        }

        override fun onFinished(report: TaskReport) {
            taskCancellation = null
            lastLogPath = report.steps.firstOrNull()?.result?.logPath?.takeIf { it.isNotBlank() }
            runtime = TaskRuntime(
                busy = false,
                currentTaskId = null,
                currentLabel = definition.label,
                state = when (report.finalOutcome) {
                    Outcome.SUCCESS -> TaskState.SUCCEEDED
                    Outcome.CANCELLED -> TaskState.CANCELLED
                    Outcome.TIMED_OUT -> TaskState.TIMED_OUT
                    Outcome.SKIPPED -> TaskState.SKIPPED
                    Outcome.FAILED -> TaskState.FAILED
                    else -> TaskState.FAILED
                },
                detail = report.message.ifBlank { definition.label },
                canCancel = false,
                operationProfile = operation.profile,
                startedAtMillis = operation.startedAtMillis,
                effects = emptySet(),
            )
            // The flash phase has finished and the coordinator gate is released. Clear the
            // runtime flash effect before opening the monitor, using the confirmed parameters.
            val finalReport = if (definition.executorKey == ExecutorKey.FLASH_MONITOR) {
                FlashMonitorOutcome.combine(report, SerialSettings(
                    port = operation.serialPort.orEmpty(),
                    baud = operation.serialBaud ?: 115200,
                )) { settings -> startSerial(settings) }
            } else report
            lastReport = finalReport
            when (definition.executorKey) {
                ExecutorKey.BUILD,
                ExecutorKey.CHECK,
                ExecutorKey.REBUILD,
                ExecutorKey.SIZE_BUILD,
                -> if (report.finalOutcome == Outcome.SUCCESS) {
                    lastBuildProfile = operation.profile
                    artifactStale = false
                    needsReconfigure = false
                }

                ExecutorKey.CONFIGURE,
                ExecutorKey.RECONFIGURE,
                ExecutorKey.FULL_CLEAN,
                -> if (report.finalOutcome == Outcome.SUCCESS) {
                    needsReconfigure = false
                    artifactStale = true
                }

                ExecutorKey.CLEAN -> if (report.finalOutcome == Outcome.SUCCESS || report.finalOutcome == Outcome.SKIPPED) {
                    artifactStale = true
                }

                else -> Unit
            }
            artifact = if (studioArtifactAllowed()) {
                computeArtifact(operation.projectRoot, operation.profile)
            } else {
                null
            }
            publish()
            notifyFinished(definition, finalReport)
            if (report.finalOutcome == Outcome.SUCCESS &&
                (definition.executorKey == ExecutorKey.SIZE || definition.executorKey == ExecutorKey.SIZE_BUILD)
            ) {
                lastSizeReport?.let { size ->
                    ApplicationManager.getApplication().invokeLater {
                        if (!project.isDisposed) TextDialog(project, "GD32 固件大小分析", size.format()).show()
                    }
                }
            }
        }
    }

    private fun notifyFinished(definition: TaskDefinition, report: TaskReport) {
        when (report.finalOutcome) {
            Outcome.SUCCESS -> if (report.warnings.isEmpty()) {
                Gd32Notifications.info(project, "GD32 Assistant", "${definition.label}：${report.message}")
            } else {
                Gd32Notifications.warn(
                    project,
                    "GD32 Assistant",
                    "${definition.label}：${report.message}\n" + report.warnings.joinToString("\n"),
                )
            }

            Outcome.CANCELLED -> Gd32Notifications.warn(project, "GD32 Assistant", "${definition.label}：${report.message}")
            Outcome.SKIPPED -> Gd32Notifications.info(project, "GD32 Assistant", "${definition.label}：${report.message}")
            else -> Gd32Notifications.error(project, "GD32 Assistant", "${definition.label}：${report.message}")
        }
    }

    private fun computeArtifact(root: Path?, profile: Profile): ArtifactState? {
        if (root == null) return null
        val artifacts = planner.artifacts(root, profile)
        val elf = Path.of(artifacts.elf)
        val exists = Files.isRegularFile(elf)
        val builtAt = if (exists) runCatching { Files.getLastModifiedTime(elf).toMillis() }.getOrNull() else null
        val bytes = if (exists) runCatching { Files.size(elf) }.getOrNull() else null
        val stale = artifactStale || needsReconfigure ||
            (exists && lastBuildProfile != null && lastBuildProfile != profile)
        return ArtifactState(
            profile = profile,
            elfPath = artifacts.elf,
            elfExists = exists,
            stale = stale,
            builtAtMillis = builtAt,
            firmwareBytes = bytes,
        )
    }

    private fun preparePresets(operation: TaskOperation): PresetPreparation {
        return when (val result = preservePresets(operation)) {
            is PresetPreparation.Ready -> PresetPreparation.Ready
            is PresetPreparation.Failed -> result
            else -> PresetPreparation.Failed("未知的预设准备结果")
        }
    }

    private fun preservePresets(operation: TaskOperation): PresetPreparation {
        return when (val result = presetManager.writeToProject(operation.projectRoot, operation.config, operation.tools)) {
            is PresetManager.WriteResult.Written,
            PresetManager.WriteResult.Unchanged,
            -> PresetPreparation.Ready

            is PresetManager.WriteResult.Rejected -> PresetPreparation.Failed(result.message)
            else -> PresetPreparation.Failed("未知的预设写入结果")
        }
    }

    private fun confirmFlash(summary: FlashSummary): Boolean {
        var approved = false
        ApplicationManager.getApplication().invokeAndWait {
            if (project.isDisposed) return@invokeAndWait
            val text = buildString {
                appendLine("将写入以下固件：")
                appendLine("  工程：${summary.projectRoot}")
                appendLine("  构建：${summary.profile.displayName} · ${summary.device?.displayName ?: summary.config.deviceId}")
                appendLine("  时钟：${summary.config.clockId.displayName}")
                appendLine("  探针：${summary.config.probeId.displayName} · SWD ${summary.swdSpeedKHz} kHz")
                appendLine("  ELF：${summary.elfPath}")
                appendLine("  SHA-256：${summary.elfSha256}")
                appendLine("  命令：${summary.commandPreview}")
                summary.monitorPort?.let { port ->
                    appendLine("  成功后监视：${port.ifBlank { "未配置串口" }} @ ${summary.monitorBaud ?: 115200}")
                }
                appendLine()
                append("烧录会连接探针并写入 Flash。确认继续？")
            }
            approved = Messages.showYesNoDialog(
                project,
                text,
                "确认烧录 ${summary.profile.displayName}",
                "烧录",
                "取消",
                Messages.getWarningIcon(),
            ) == Messages.YES
        }
        return approved
    }

    private fun confirmDelete(summary: DeleteSummary): Boolean {
        var approved = false
        ApplicationManager.getApplication().invokeAndWait {
            if (project.isDisposed) return@invokeAndWait
            val text = buildString {
                appendLine("将只删除当前构建类型的插件受管构建目录：")
                appendLine("  ${summary.buildDirectory}")
                appendLine()
                appendLine("只删除构建缓存和产物；源码、project.json、预设和另一个构建类型不变。")
                if (!summary.ownerKnown) {
                    appendLine("该目录没有插件所有权标记，但 CMakeCache 指向本工程；继续视为显式认领。")
                }
                append("确认删除？")
            }
            approved = Messages.showYesNoDialog(
                project,
                text,
                "清除构建目录 ${summary.profile.displayName}",
                "删除",
                "取消",
                Messages.getWarningIcon(),
            ) == Messages.YES
        }
        return approved
    }

    fun lastLogPath(): String? = lastLogPath

    fun localSerialSettings(): SerialSettings = SerialSettings(
        port = localSettings.serialPort(),
        baud = localSettings.baudRate(),
    )

    /** Opens the serial monitor. Returns null on success, or a user-facing error message. */
    fun startSerial(settings: SerialSettings = localSerialSettings()): String? {
        if (runtime.busy && definitionEffectsBlockSerial()) {
            return "烧录或清理任务正在运行，暂不能打开串口监视"
        }
        val error = serialMonitor.open(settings)
        serialOpen = serialMonitor.snapshot().open
        publish()
        return error
    }

    fun stopSerial() {
        serialMonitor.close()
        serialOpen = false
        publish()
    }

    fun sendSerial(text: String, lineEnding: LineEnding): String? = serialMonitor.send(text, lineEnding)

    private fun definitionEffectsBlockSerial(): Boolean =
        runtime.effects.any { it == io.github.gd32assistant.tasks.TaskEffect.WRITE_FLASH || it == io.github.gd32assistant.tasks.TaskEffect.DELETE_MANAGED_BUILD }

    fun serialSnapshot() = serialMonitor.snapshot()

    fun lastSizeReport(): SizeReport? = lastSizeReport

    override fun dispose() {
        coordinator.cancel()
        serialMonitor.dispose()
        outputStore.dispose()
        listeners.clear()
    }

    private fun publish() {
        if (project.isDisposed) return
        if (!publishScheduled.compareAndSet(false, true)) return
        ApplicationManager.getApplication().invokeLater {
            publishScheduled.set(false)
            if (project.isDisposed) return@invokeLater
            val current = snapshot()
            listeners.forEach { runCatching { it(current) } }
        }
    }

    private val TERMINAL = setOf(
        TaskState.SUCCEEDED,
        TaskState.FAILED,
        TaskState.CANCELLED,
        TaskState.TIMED_OUT,
        TaskState.SKIPPED,
    )
}
