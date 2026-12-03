# 已知限制

## 验证范围

- **没有开发板和探针**：烧录、实机调试、真实时钟频率、LED 心跳等 H01–H07 全部未执行。
  插件只完成了无硬件可做的部分（构建、CTest 固件检查、OpenOCD `noinit` 配置解析、
  插件打包与沙箱加载）。
- **GUI 自动化缺失**：向导点击、设置页 Apply/Cancel、工具窗口按钮、取消交互、深浅主题、
  关闭/重开工程等需要真实桌面操作的项目未自动化，TEST-REPORT 中对应 ID 为 NOT_RUN。
- **Plugin Verifier 未运行**：`./gradlew verifyPlugin` 需要下载多 GB IDE 归档，本机网络过慢，
  约 30 分钟后中止；没有 verifier 报告。
- **CLion 加载预设有待手工确认**：CLion 不会自动启用 `CMakeUserPresets.json`；用户需在
  CLion 中选择 `gd32-assistant-debug/release`。模板 CMakeLists 增加了“未启用预设时也使用
  Arm toolchain”的兜底，命令行已验证，但 CLion 内的预设选择流程未截图验证。

## 功能范围

- 仅 GD32F303CCT6 一个设备；`scripts/verify_firmware.py` 的检查（76 向量、256K/48K、
  `g_milliseconds`/`g_heartbeat` 等符号）也是该型号与模板专用，不能拿去检查别的芯片。
- 仅 Linux x86_64 本地 CLion 2026.2。
- 仅 ST-Link 与 CMSIS-DAP 的 OpenOCD 配置；GD-Link、J-Link、串口/DFU 烧录不支持。
- 只有 CMake + Ninja；不支持 Makefile 工程、STM32CubeMX 工程、Keil/IAR 工程自动迁移。
- 不提供图形 PinMux、时钟树、外设代码生成、在线固件库下载。
- 自动创建 CLion run configuration：未找到可验证的公开 API，首版提供“调试配置说明 + 复制参数”。
- 工程识别依赖 `.gd32/project.json`；普通 CMake 工程需要用工具窗口的“采用为 GD32 工程”按钮
  显式标记（写入标记与预设，不改源码）。

## 路径与字符

- 支持空格、中文和普通英文符号。
- **不支持** `{`、`}`、`;`、换行、NUL：这些字符会破坏 CMake 列表参数或模板中的
  Tcl `program {ELF}` 调用；插件在向导、工具设置、模板清单入口统一拒绝并说明原因。
- 没有做跨文件系统的“原子 rename”承诺：目标目录与 staging 必须位于同一父目录（实现如此）。

## 工具与行为

- 未配置 OpenOCD 时：构建与固件检查仍可用，无板检查会明确写
  “固件检查通过；OpenOCD 检查未执行”，不会说“全部通过”。
- 未配置 Arm GDB 时：构建、检查、烧录不受影响，图形调试不可用并在检查结果/调试说明中标注。
- PATH 中的 `openocd` 可能是 ESP32 分支；设置页与检查结果会显示实际路径，发现 esp32 字样给出警告。
- CMake 版本要求 ≥ 3.25（presets schema 6）；低于此版本检查结果为“不兼容”。
- 插件不清理旧的 CMake cache；若切换编译器导致 cache 冲突，需要用户选择新的构建目录或自行清理，
  插件不会递归删除未知目录。

## 模板说明

- 模板相对参考工程有三处已记录修改（见 README / DECISIONS）：presets 最低版本 3.25、
  toolchain 中 GDB 可选、生成工程 README 与 GDB 脚本改写为当前构建目录。
- 生成工程不附带“已在某台机器验证通过”的历史结论；模板来源与许可证在
  `third_party/README.md`、`third_party/LICENSE`、`third_party/manifest.json` 中。
- `.gitignore` 在模板资源中以 `gitignore` 存储（Gradle 资源处理会丢弃点文件），生成时恢复为
  `.gitignore`。

## 取消与失败语义

- 取消构建/烧录会终止插件启动的进程树，但不保证目标 Flash 处于完整状态；界面不会显示“已回滚”。
- Flash 确认后若源码/配置变化，ELF 哈希不一致时中止，而不是继续下载旧/新不一致的固件。
- 任务失败保留日志与用户选择；成功只在所有必需步骤 exit=0 且产物存在时展示。
