package io.github.gd32assistant.tasks

/**
 * Why a task can run. These flags drive availability and the scheduler: read-only actions may run
 * beside a monitor, while any mutation holds the project task gate.
 */
enum class TaskEffect {
    READ_PROJECT,
    MUTATE_BUILD,
    DELETE_MANAGED_BUILD,
    WRITE_FLASH,
    CONNECT_SERIAL,
}

enum class TaskGroup(val id: String, val label: String, val order: Int) {
    BUILD("build", "构建", 10),
    VERIFY("verify", "验证", 20),
    FLASH("flash", "烧录与调试", 30),
    SERIAL("serial", "串口", 40),
    ANALYSIS("analysis", "分析与文件", 50),
    PROJECT("project", "工程与帮助", 60),
}

/** Identifies the implementation that executes a task. UI-only keys are dispatched in the IDE layer. */
enum class ExecutorKey {
    BUILD,
    CHECK,
    CONFIGURE,
    RECONFIGURE,
    REBUILD,
    CLEAN,
    FULL_CLEAN,
    FLASH,
    FLASH_MONITOR,
    SIZE,
    SIZE_BUILD,
    CHECK_TOOLS,
    EXPORT_DIAGNOSTICS,
    OPEN_FIRMWARE,
    OPEN_LOG,
    NEW_PROJECT,
    ADOPT_PROJECT,
    HELP,
    DEBUG_GUIDE,
    OPEN_MONITOR,
    STOP_MONITOR,
    REFRESH,
}

/**
 * Immutable description of one task. The tree, menus, toolbars and keyboard shortcuts all resolve
 * the same definition and availability; no renderer switches on a translated label string.
 */
data class TaskDefinition(
    val id: String,
    val group: TaskGroup,
    val order: Int,
    val label: String,
    val description: String,
    val iconKey: String,
    val effects: Set<TaskEffect>,
    val executorKey: ExecutorKey,
    val requiresProject: Boolean = true,
    val producesFirmware: Boolean = false,
    val needsConfirmation: Boolean = false,
) {
    val isUiOnly: Boolean
        get() = executorKey in UI_ONLY

    companion object {
        private val UI_ONLY = setOf(
            ExecutorKey.OPEN_FIRMWARE,
            ExecutorKey.OPEN_LOG,
            ExecutorKey.NEW_PROJECT,
            ExecutorKey.ADOPT_PROJECT,
            ExecutorKey.HELP,
            ExecutorKey.DEBUG_GUIDE,
            ExecutorKey.OPEN_MONITOR,
            ExecutorKey.STOP_MONITOR,
            ExecutorKey.REFRESH,
        )
    }
}

/**
 * Fixed, ordered task catalog for V2. Unknown ids are rejected instead of silently ignored, and
 * the constructor asserts that ids and per-group order values are unique.
 */
object TaskRegistry {

    val groups: List<TaskGroup> = TaskGroup.entries.sortedBy { it.order }

    val tasks: List<TaskDefinition> = listOf(
        task("build", TaskGroup.BUILD, 10, "构建", "配置（如需要）并构建当前构建类型的固件", "build",
            setOf(TaskEffect.MUTATE_BUILD), ExecutorKey.BUILD, producesFirmware = true),
        task("configure", TaskGroup.BUILD, 20, "配置 CMake", "只生成构建系统，不编译、不烧录", "configure",
            setOf(TaskEffect.MUTATE_BUILD), ExecutorKey.CONFIGURE),
        task("reconfigure", TaskGroup.BUILD, 30, "重新配置", "保留构建目录并重新生成插件预设后配置", "reconfigure",
            setOf(TaskEffect.MUTATE_BUILD), ExecutorKey.RECONFIGURE),
        task("rebuild", TaskGroup.BUILD, 40, "重新构建", "配置 → 清理 → 构建，失败即停止", "rebuild",
            setOf(TaskEffect.MUTATE_BUILD), ExecutorKey.REBUILD, producesFirmware = true),
        task("clean", TaskGroup.BUILD, 50, "清理构建产物", "对当前受管构建目录执行 CMake clean", "clean",
            setOf(TaskEffect.MUTATE_BUILD), ExecutorKey.CLEAN),
        task("fullClean", TaskGroup.BUILD, 60, "清除构建目录并重新配置…", "只删除当前插件受管构建目录，然后重新配置", "delete",
            setOf(TaskEffect.MUTATE_BUILD, TaskEffect.DELETE_MANAGED_BUILD), ExecutorKey.FULL_CLEAN,
            needsConfirmation = true),

        task("check", TaskGroup.VERIFY, 10, "无板检查", "构建、CTest、固件布局检查；OpenOCD 只解析配置", "check",
            setOf(TaskEffect.MUTATE_BUILD), ExecutorKey.CHECK, producesFirmware = true),
        task("checkTools", TaskGroup.VERIFY, 20, "检查工具环境", "检查当前工具配置是否满足构建/烧录要求", "tools",
            setOf(TaskEffect.READ_PROJECT), ExecutorKey.CHECK_TOOLS, requiresProject = false),

        task("flash", TaskGroup.FLASH, 10, "烧录并校验…", "准备构建 → 摘要确认 → 同一会话内写入并校验", "flash",
            setOf(TaskEffect.MUTATE_BUILD, TaskEffect.WRITE_FLASH), ExecutorKey.FLASH,
            producesFirmware = true, needsConfirmation = true),
        task("flashMonitor", TaskGroup.FLASH, 20, "烧录后打开串口监视…", "烧录成功后打开配置的串口监视；失败则不打开", "flashMonitor",
            setOf(TaskEffect.MUTATE_BUILD, TaskEffect.WRITE_FLASH, TaskEffect.CONNECT_SERIAL), ExecutorKey.FLASH_MONITOR,
            producesFirmware = true, needsConfirmation = true),
        task("debugGuide", TaskGroup.FLASH, 30, "调试配置辅助", "显示 CLion 内置调试配置步骤与当前 ELF 路径", "debug",
            setOf(TaskEffect.READ_PROJECT), ExecutorKey.DEBUG_GUIDE),

        task("monitorOpen", TaskGroup.SERIAL, 10, "打开监视器", "打开配置的串口并显示设备数据", "terminal",
            setOf(TaskEffect.CONNECT_SERIAL), ExecutorKey.OPEN_MONITOR),
        task("monitorStop", TaskGroup.SERIAL, 20, "停止监视", "关闭串口，不重新烧录、不复位芯片", "stop",
            setOf(TaskEffect.CONNECT_SERIAL), ExecutorKey.STOP_MONITOR),

        task("size", TaskGroup.ANALYSIS, 10, "固件大小分析", "只读分析当前 ELF 的段/符号与 Flash/RAM 预算", "size",
            setOf(TaskEffect.READ_PROJECT), ExecutorKey.SIZE),
        task("sizeBuild", TaskGroup.ANALYSIS, 20, "构建并分析大小", "显式构建后分析新固件，不存在旧 ELF 时使用", "sizeBuild",
            setOf(TaskEffect.MUTATE_BUILD), ExecutorKey.SIZE_BUILD, producesFirmware = true),
        task("openFirmware", TaskGroup.ANALYSIS, 30, "打开固件目录", "在系统文件管理器中打开当前构建类型的产物目录", "folder",
            setOf(TaskEffect.READ_PROJECT), ExecutorKey.OPEN_FIRMWARE),
        task("openLog", TaskGroup.ANALYSIS, 40, "打开本次日志", "打开最近一次任务日志或日志目录", "log",
            setOf(TaskEffect.READ_PROJECT), ExecutorKey.OPEN_LOG),
        task("exportDiagnostics", TaskGroup.ANALYSIS, 50, "导出环境诊断…", "预览并导出白名单字段的 JSON/TXT 诊断", "export",
            setOf(TaskEffect.READ_PROJECT), ExecutorKey.EXPORT_DIAGNOSTICS, requiresProject = false),

        task("newProject", TaskGroup.PROJECT, 10, "新建 GD32 工程…", "打开原生 CLion 新建工程入口", "new",
            setOf(TaskEffect.READ_PROJECT), ExecutorKey.NEW_PROJECT, requiresProject = false),
        task("adoptProject", TaskGroup.PROJECT, 20, "采用现有模板工程…", "为已验证的模板工程写入可分享元数据", "adopt",
            setOf(TaskEffect.MUTATE_BUILD), ExecutorKey.ADOPT_PROJECT, requiresProject = false),
        task("help", TaskGroup.PROJECT, 30, "使用说明 / 关于与验证范围", "本地说明、已知限制与证据范围", "help",
            setOf(TaskEffect.READ_PROJECT), ExecutorKey.HELP, requiresProject = false),
    )

    private val byId: Map<String, TaskDefinition> = tasks.associateBy { it.id }

    init {
        require(byId.size == tasks.size) { "task ids must be unique" }
        tasks.groupBy { it.group }.forEach { (group, list) ->
            require(list.map { it.order }.toSet().size == list.size) { "duplicate order in ${group.id}" }
        }
    }

    fun byId(id: String): TaskDefinition? = byId[id]

    fun require(id: String): TaskDefinition =
        byId[id] ?: throw IllegalArgumentException("unknown task id: $id")

    fun forGroup(group: TaskGroup): List<TaskDefinition> =
        tasks.filter { it.group == group }.sortedBy { it.order }

    private fun task(
        id: String,
        group: TaskGroup,
        order: Int,
        label: String,
        description: String,
        iconKey: String,
        effects: Set<TaskEffect>,
        executorKey: ExecutorKey,
        requiresProject: Boolean = true,
        producesFirmware: Boolean = false,
        needsConfirmation: Boolean = false,
    ) = TaskDefinition(
        id = id,
        group = group,
        order = order,
        label = label,
        description = description,
        iconKey = iconKey,
        effects = effects,
        executorKey = executorKey,
        requiresProject = requiresProject,
        producesFirmware = producesFirmware,
        needsConfirmation = needsConfirmation,
    )
}
