# GD32 Assistant — CLion 插件

GD32 开发助手：在 CLion 内创建 GD32F303CCT6 的 CMake 工程、检查工具链、构建 Debug/Release
固件、做无板检查、显式烧录，并生成 CLion 调试配置说明。

首版范围（严格按交接包 `01-REQUIREMENTS.md`）：

- 宿主：Linux x86_64 本地 CLion 2026.2（实测 CLion 2026.2.2，build `CL-262.10315.131`）。
- 芯片：仅 GD32F303CCT6（Cortex-M4F，256 KiB Flash / 48 KiB SRAM，LQFP48）。
- 工具：Arm GNU Toolchain、CMake ≥ 3.25、Ninja、Python 3；OpenOCD 用于硬件操作；
  Arm GDB 仅用于图形调试（可选）。
- 探针：ST-Link、CMSIS-DAP。
- 不包含：Windows/macOS、其他 GD32/STM32 芯片、Keil/IAR 迁移、在线固件下载、PinMux/时钟树。

## 安装

1. 构建产物：`build/distributions/gd32-assistant-1.0.0.zip`（也可以通过
   `./gradlew buildPlugin` 重新生成）。
2. CLion → `Settings` → `Plugins` → 齿轮 → `Install Plugin from Disk…` → 选择该 ZIP → 重启。
3. 打开 `Settings` → `Tools` → `GD32 Assistant` 配置工具路径（可用“自动检测建议”填入空字段，
   点击 `Apply` 才保存）。

## 首次使用

1. 设置工具并点击“检查环境”（只读检查，不连接开发板、不安装软件）。
2. `Tools` → `GD32 Assistant` → `新建 GD32 工程…`，或使用工具窗口中的“新建工程…”。
3. 选择目录、时钟和探针；点击 OK 后在后台生成工程，完成后自动在 CLion 中打开。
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
./gradlew buildPlugin          # -> build/distributions/gd32-assistant-1.0.0.zip
./gradlew test                 # 87 个纯 JVM 测试（7 个集成测试默认跳过）
./gradlew test -Pgd32Integration=true   # 额外 7 个真实工具链集成测试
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
    execution/   命令计划、进程运行、任务协调
    ide/         Action、ToolWindow、设置页、对话框、调试说明
  src/main/resources/META-INF/plugin.xml
  src/main/resources/devices/gd32f303cct6.json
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
- 模板相对参考工程做了三处**已记录**的修改：presets 最低版本 3.25；toolchain 中 GDB 改为可选；
  `README.md` / `debug/gd32f303cc.gdb` 改写为面向生成工程的说明。厂商源码未改动。

## 已知限制

见 [docs/known-limitations.md](docs/known-limitations.md)。要点：

- 没有开发板和探针，所有硬件步骤（H01–H07）标为 **未执行**；烧录功能已实现并用 Mock 验证门禁。
- 仅验证 CLion 2026.2.2 / Linux x86_64；其他补丁版本未验证。
- 只有 GD32F303CCT6 一个设备；`verify_firmware.py` 也是该型号专用。
- 打开的工程必须带 `.gd32/project.json` 标记；已有模板工程需通过“采用为 GD32 工程”按钮显式标记。
- 图形调试配置需要用户按“调试配置说明”手工创建（公开 API 无可验证的自动创建方案）。
- 路径不支持 `{ } ; 换行`（会破坏模板中的 Tcl `program {ELF}` 与 CMake 列表），其余空格/中文均支持。
