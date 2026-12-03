# 架构

## 分层

```text
src/main/kotlin/io/github/gd32assistant/
  domain/      纯数据与规则，不依赖 IDE UI
    Models.kt            DeviceDefinition / ProjectConfig / CommandSpec / TaskReport
    DeviceRepository.kt  读取并严格校验 /devices/gd32f303cct6.json
    ProjectConfigStore   .gd32/project.json 读写（原子写）
    ProjectDetector      插件标记 + 关键文件 → Supported / Unsupported / Corrupt
    PathPolicy           统一路径规则（空格/中文可用；{ } ; 换行拒绝）
  template/
    TemplateSource       从插件 JAR 读取模板，逐文件校验 size + SHA-256
    PresetManager        CMakeUserPresets.json 合并（owner 标记、冲突拒绝、幂等、原子写）
    ProjectGenerator     staging → 校验 → 原子 rename；取消清理；不覆盖非空目录
  tools/
    ToolchainSettings    全局工具路径（PersistentStateComponent）
    ToolchainSnapshot    任务开始时冻结的不可变快照
    AutoDetect           只填充空字段的建议值
    ToolDetector         只读版本/能力检查（CMake/CTest/Ninja/Python/ARM GCC/GDB/OpenOCD）
  execution/
    CommandPlanner       操作 → 确定性 CommandSpec 列表（不执行）
    ProcessRunner        GeneralCommandLine + createProcess；双流读取、超时、取消、有界缓冲
    TaskCoordinator      单任务门禁、阶段顺序、失败传播、Flash 前 ELF 哈希复核
  ide/
    Actions              菜单入口（新建工程 / 打开面板 / 设置）
    Gd32NewProjectDialog 向导表单
    Gd32ToolWindowPanel  主面板：状态、按钮、控制台、工程设置、采用工程
    Gd32SettingsConfigurable / ToolchainSettingsPanel  设置页 + 环境检查
    DebugGuideService    调试配置说明（纯函数，可单测）
    Dialogs / Notifications / PathInputField
```

## 数据流

```text
向导收集参数
  → ProjectGenerator(Request)
      模板清单校验 → 写 staging（81 文件 + .gd32/project.json + CMakeUserPresets.json）
      → verifyStaging → rename 到目标目录
  → 用户打开工程（ProjectUtil.openOrImport）

工具窗口按钮
  → TaskCoordinator（每工程一个实例）
      → CommandPlanner 生成 PlannedStep 列表
      → ProcessRunner 逐个执行，输出流式进入 ConsoleView 与 .gd32/logs/*.log
      → TaskReport（步骤结果、最终 outcome、产物路径、跳过项）
  → 面板更新状态/通知
```

## 线程模型

- UI 线程只做组件更新；生成工程、工具检查、构建/检查/烧录都在后台线程
  （`Task.Backgroundable` 或 `executeOnPooledThread`）。
- 控制台输出由后台线程写入 `ConcurrentLinkedQueue`，在 EDT 上批量 `ConsoleView.print`，
  避免逐行 `invokeLater` 淹没事件队列。
- 取消：面板按钮/进度条 → `TaskCoordinator.cancel()` → 监视线程 `destroy()` 本任务进程树，
  2 秒内未退出再 `destroyForcibly()`；只处理自己启动的进程。
- 任务门禁：`AtomicBoolean`，同一工程同时只允许一个会改变构建状态的任务；按钮、菜单共用同一协调器。

## 进程模型

- 所有外部命令都用 `GeneralCommandLine`：可执行文件 + argv 列表 + 工作目录 + 环境 + 字符集，
  从不拼接 shell。
- stdout/stderr 由两个线程同时读取，避免管道填满死锁；内存只保留最近 2 MiB，完整输出写入
  `.gd32/logs/<时间戳>-<任务>.log`。
- `CommandSpec.hardwareEffect` 明确区分 `NONE` / `WRITE_FLASH`；命令计划测试断言无板检查不含
  `init`/`load`/`flash`，烧录步骤必须是 `WRITE_FLASH`。

## 安全边界

- 无板检查只调用 `cmake --build <dir> --target openocd-check`（`-c noinit`）与 CTest。
- 烧录是独立按钮：先配置+构建，再显示确认摘要（型号/探针/profile/ELF/Flash 区间/OpenOCD），
  用户确认后才执行 `flash`；执行前再次构建并比较 ELF SHA-256，变化则中止。
- 工程生成只写目标目录：唯一 staging 子目录 → 校验 → rename；失败/取消只清理 staging。
- 不写 `.idea`、不反射、不改用户系统配置、不安装软件、不联网。
- 预设合并只修改带 `io.github.gd32assistant/1.0` owner 标记的条目；同名无标记 → 拒绝写入。

## 文件格式

- `devices/gd32f303cct6.json`：schemaVersion 1，加载时校验字段、范围、枚举与 OpenOCD 一致性。
- `.gd32/project.json`：`schemaVersion/templateId/templateVersion/deviceId/clockId/probeId`。
- `CMakeUserPresets.json`：version 6（CMake ≥3.25），`gd32-assistant-debug/release` 三种 preset，
  cacheVariables 只写已配置的工具路径。
- `templates/gd32f303cc-v1/manifest.json`：`{path,size,sha256}` 列表，生成时逐个校验。

## 扩展点

- 新芯片：新增 `devices/<id>.json`、新模板目录与 `templateId`，在 `DeviceRepository.fromResources`
  注册；`verify_firmware.py` 与 CTest 参数需随芯片扩展（当前为 GD32F303CCT6 专用）。
- 新探针：`ProbeId` 枚举 + 模板 `openocd/<id>.cfg`。
- 新操作：在 `CommandPlanner` 增加计划并复用 `TaskCoordinator` 门禁与报告结构。
