# GD32 Assistant 2.0.4 — CLion 插件

GD32 开发助手：在 CLion 原生 New Project 中创建 GD32F303 系列的 CMake 工程，以
“任务 / 设置 / 工程配置 / 输出”四个页签完成工具检查、构建/检查、配置/清理/重建、
大小分析、显式烧录与主机串口监视，并生成 CLion 调试配置说明。

2.0.1 修复烧录后串口监视、串口重开/HEX/短写/日志覆盖和任务取消，改善高吞吐显示；本轮完整集成 165 项全部通过。详见 [检查报告](docs/review-20261204/REVIEW.md)。

2.0.2 首次打开空白工具设置会自动填入检测建议；“检查当前配置”验证表单，Apply 后任务状态立即刷新。见 [截图问题修复](docs/review-20261204/SETUP-FIX.md)。

2.0.3 在两个新建入口加入可用的芯片选择，显示容量/封装，目录预览实时更新；新型号的链接脚本、固件布局检查、OpenOCD Flash 容量与大小报告使用实际参数。已有工程保持原型号；更换型号请创建新工程，不能只改 `.gd32/project.json`。模板与固件文件名保留原 `gd32f303cc` 前缀以兼容现有任务路径。详见 [本轮记录](docs/review-20261204/CHIPS.md)。

2.0.4 新建页面统一为“工程位置 → 芯片 → 时钟与探针 → 创建摘要”：型号搜索、最近成功创建的 5 个型号、Flash/RAM/封装分栏、高级参数折叠、晶振要求与工具配置入口实时联动。两个入口共享同一组件；最近使用保存在 IDE 本机配置，不写入工程。详见 [界面改进与验证](docs/review-20261204/WIZARD.md)。

V2 的关键变化：

- 欢迎页 `New Project` 与 `File → New → Project` 的 **Embedded → GD32** 原生类型；
  创建后自动加入 CLion CMake 工作区。
- 每个工程唯一的 `Gd32ProjectService` + 单一 `TaskCoordinator`；任务树、菜单、工具栏、
  快捷键共用同一 availability/门禁。
- 任务分类树、搜索、禁用原因、空态、键盘操作；本机设置/工程配置使用草稿 + Apply/Reset。
- 新任务：Configure、Reconfigure、Rebuild、Clean、受控 Full Clean、真实 ELF 大小分析。
- Flash 确认在任务门禁内；取消是 CANCELLED；一次流水线只发一次完成通知。
- Flash 后可打开串口监视；串口与构建输出分离，PTY 软件测试通过。

V2 范围（在 V1 基础上）：

- 宿主：Linux x86_64 本地 CLion 2026.2（实测 CLion 2026.2.2，build `CL-262.10315.131`）。
- 芯片：GD32F303CBT6 / CCT6 / RCT6 / RET6 / VCT6 / VET6（Cortex-M4F，128–512 KiB Flash / 32–64 KiB SRAM）。详见 [型号与参数来源](docs/chips/README.md)。
- 工具：Arm GNU Toolchain、CMake ≥ 3.25、Ninja、Python 3；OpenOCD 用于硬件操作；
  Arm GDB 仅用于图形调试（可选）。
- 探针：ST-Link、CMSIS-DAP。
- 不包含：Windows/macOS、上述型号以外的 GD32/STM32 芯片、Keil/IAR 迁移、在线固件下载、PinMux/时钟树。

## 安装

1. 构建产物：`build/distributions/gd32-assistant-2.0.4.zip`（也可以通过
   `./gradlew buildPlugin` 重新生成）。
2. CLion → `Settings` → `Plugins` → 齿轮 → `Install Plugin from Disk…` → 选择该 ZIP → 重启。
3. 打开 `Settings` → `Tools` → `GD32 Assistant` 配置工具路径（可用“自动检测建议”填入空字段，
   点击 `Apply` 才保存）。

## 首次使用

1. 设置工具并点击“检查环境”（只读检查，不连接开发板、不安装软件）。
2. `Tools` → `GD32 Assistant` → `新建 GD32 工程…`，或使用工具窗口中的“新建工程…”。
3. 选择目录、完整芯片型号、时钟和探针；点击 OK 后在后台生成工程，完成后自动在 CLion 中打开。
4. 在 CLion 中加载插件生成的 `CMakeUserPresets.json` 预设（`gd32-assistant-debug` /
   `gd32-assistant-release`），然后打开 `View → Tool Windows → GD32 Assistant`。
5. 工具窗口：构建 / 无板检查 / 烧录… / 调试配置说明 / 打开固件目录 / 工具设置。
6. 烧录前会展示型号、探针、构建类型、ELF 绝对路径、Flash 区间和 OpenOCD 路径；
   取消不会启动任何硬件操作。

调试：点击“调试配置说明”按提示在 CLion 中创建 `OpenOCD Download & Run` 或
`Embedded GDB Server` 配置；插件不会写 `.idea` 私有文件，也不会自动启动 OpenOCD server。

## 构建插件

要求：

- 与目标 IDE 一致的 JDK：本机为 CLion 自带 JBR 25.0.4（`<CLION_HOME>/jbr`）。
- 网络：首次构建会从 Gradle Plugin Portal / Maven Central / IntelliJ 仓库下载依赖。
- 可选的本地 SDK：设置 `GD32_CLION_HOME=<CLion 安装目录>` 直接使用本机 CLion；
  未设置时按 `2026.2.2` 从 IntelliJ 仓库解析（`-Pgd32.clionVersion=…` 可改）。

```bash
export GD32_CLION_HOME="$HOME/.local/share/JetBrains/Toolbox/apps/clion"
export JAVA_HOME="$GD32_CLION_HOME/jbr"
./gradlew buildPlugin          # -> build/distributions/gd32-assistant-2.0.4.zip
./gradlew test                 # 纯 JVM + INT 测试（真实工具链集成默认跳过）
./gradlew test -Pgd32Integration=true   # 额外真实工具链/ELF/PTY 集成测试
./gradlew runIde               # 启动隔离沙箱 CLion 验证插件加载
./gradlew verifyPlugin         # IntelliJ Plugin Verifier（需要网络下载 verifier）
```

慢速网络下可创建**不提交**的 `local.properties`：

```properties
gd32.mirrors=aliyun
```

它只影响 Maven 依赖镜像，不影响产物内容。Gradle Wrapper 固定 9.8.1 并校验
`distributionSha256Sum`（见 `gradle/wrapper/gradle-wrapper.properties`）。

## 目录

```text
clion-plugin/
  build.gradle.kts / settings.gradle.kts / gradle.properties
  gradlew, gradle/wrapper/                 固定版本 Gradle Wrapper
  src/main/kotlin/io/github/gd32assistant/
    domain/      设备库、工程配置、路径策略、工程识别（无 IDE UI 依赖）
    template/    模板资源、预设合并、staging 生成器
    tools/       工具设置、自动检测、环境检查
    execution/   命令计划、进程运行、任务协调、受管构建删除
    tasks/       任务注册表、可用性（树/菜单/快捷键共用）
    state/       项目级服务、快照、输出缓冲、本机设置、Flash+Monitor 结果
    analysis/    ELF size/readelf/nm 解析与口径
    serial/      SerialTransport、jSerialComm 后端、增量 UTF-8、会话循环
    configuration/ 两文件配置事务、冲突检测、回滚
    ide/         Action、ToolWindow、四个页面、对话框、调试说明
  src/main/resources/META-INF/plugin.xml
  src/main/resources/devices/index.json + 六份型号定义
  src/main/resources/templates/gd32f303cc-v1/   （81 个文件 + manifest.json）
  src/test/kotlin/…                           单元测试与真实工具链集成测试
  tools/sync_template.py                      从参考固件重新生成模板资源
  docs/                                       架构、兼容性、已知限制
  STATUS.md / DECISIONS.md / TEST-REPORT.md   实施记录
```

## 模板与第三方代码

- 模板来自原固件工程 `../gdtest/`，由 `tools/sync_template.py` 复制并记录 size + SHA-256；
  交接包中的冻结副本仍保留在 `../handoff/gd32-clion-handoff/reference-firmware/`。
- 生成器只从插件 JAR 读取资源；运行时不会访问参考工程或本机绝对路径。
- 厂商库（GigaDevice GD32F30x CMSIS/SPL，固定提交
  `4ead0d8a549820330ebb5e03907fb8bb2e6ac5b5`）逐字节保留，许可证见
  `third_party/LICENSE` 与 `third_party/README.md`。
- 基础模板相对参考工程做了三处**已记录**的修改：presets 最低版本 3.25；toolchain 中 GDB 改为可选；
  `README.md` / `debug/gd32f303cc.gdb` 改写为面向生成工程的说明。厂商源码未改动。

## 已知限制

见 [docs/v2/known-limitations.md](docs/v2/known-limitations.md)（V2）与 [docs/known-limitations.md](docs/known-limitations.md)（V1）。要点：

- 没有开发板和探针，所有硬件步骤（H01–H07）标为 **未执行**；烧录功能已实现并用 Mock 验证门禁。
- 仅验证 CLion 2026.2.2 / Linux x86_64；其他补丁版本未验证。
- 只有 GD32F303CCT6 一个设备；`verify_firmware.py` 也是该型号专用。
- 打开的工程必须带 `.gd32/project.json` 标记；已有模板工程需通过“采用为 GD32 工程”按钮显式标记。
- 2.0.0 新增 jSerialComm（Apache-2.0）用于串口；依赖与许可见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)。
- 图形调试配置需要用户按“调试配置说明”手工创建（公开 API 无可验证的自动创建方案）。
- 路径不支持 `{ } ; 换行`（会破坏模板中的 Tcl `program {ELF}` 与 CMake 列表），其余空格/中文均支持。
