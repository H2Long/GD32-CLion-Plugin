# GD32 Assistant 2.0 用户手册

## 支持范围

- Linux x86_64，CLion 2026.2（实测 `CL-262.10315.131`）。
- GD32F303CCT6、内置模板 `gd32f303cc-v1`、三种时钟（IRC8M、IRC8M+PLL 120 MHz、
  HXTAL 8 MHz+PLL 120 MHz）。
- Arm GNU Toolchain、CMake ≥ 3.25、Ninja、Python 3；OpenOCD（烧录/无板 noinit）；
  Arm GDB（可选，调试用）。
- ST-Link、CMSIS-DAP。
- 没有开发板时，构建/检查/大小分析/PTY 串口可验证；真实烧录、真实串口、图形调试为 NOT_RUN。

## 安装

1. `Settings → Plugins → ⚙ → Install Plugin from Disk…` 选择
   `build/distributions/gd32-assistant-2.0.0.zip`，重启 CLion。
2. `Settings → Tools → GD32 Assistant` 配置工具路径，点 Apply。
3. 需要串口时，在插件“设置”页选择本机串口；它不会写入工程。

## 新建工程（原生入口）

`Welcome → New Project` 或 `File → New → Project` → **Embedded → GD32**：

- 位置、芯片、模板、C 标准由原生向导显示；时钟/探针在本插件表单中选择。
- 工具未配置也能创建；构建/烧录任务会保持禁用并说明原因。
- 创建后插件把工程加入 CLion CMake 工作区；日志应出现
  `CMake Presets：Loaded 7 new presets`。
- 若工程已打开但 CMake 未加载，使用 `Tools → CMake → Reload CMake Project`。

`Tools → 新建 GD32 工程…` 仍保留，使用同一 `CreateGd32ProjectUseCase` 生成同样的芯片/模板事实。

## 四个页签

**任务**：项目摘要、Debug/Release 构建上下文、任务搜索、分组任务树。
单击选中、双击或 Enter 执行；分组单击展开/折叠；不可用任务显示灰色并可在右键查看原因。
**设置**：本机串口/波特率/显示选项、只读工具摘要、“检查当前配置”。有草稿时 Apply/Reset。
**工程配置**：时钟/探针草稿，Apply 写入 `.gd32/project.json` + `CMakeUserPresets.json`，
冲突会保留草稿并要求重置；应用后需要重新配置。
**输出**：原生 ConsoleView + 独立串口监视区域；停止/清屏/复制/打开日志。

## 任务语义

| 任务 | 行为 |
| --- | --- |
| 构建 | Save All → 配置 → 构建 → 验证 ELF/HEX/BIN/MAP |
| 配置 CMake | 只生成构建系统，不要求 ELF |
| 重新配置 | 重新生成插件预设后配置，不删除目录 |
| 重新构建 | 配置 → 清理 → 构建，失败即停止 |
| 清理构建产物 | CMake clean；无 CMakeCache 时 SKIPPED（无需清理） |
| 清除构建目录并重新配置… | 确认后只删除当前受管 Debug/Release 目录，再配置；不删除源码/另一个 profile |
| 无板检查 | 构建 + CTest + 可选 OpenOCD noinit；没有 OpenOCD 时只跳过该步 |
| 烧录并校验… | 准备构建 → 摘要确认 → 同一门禁内校验 ELF SHA-256 → 写入/校验/复位 |
| 烧录后打开串口监视… | 烧录成功才打开串口；失败/取消不打开；监视失败保留烧录成功并标部分结果 |
| 固件大小分析 | 只读分析当前 ELF：Flash=text+data，RAM 静态=data+(bss-栈预留)，栈单列 |
| 构建并分析大小 | 显式构建后分析；没有 ELF 时用这个入口 |
| 打开监视器 / 停止监视 | 打开/关闭串口，不影响构建；烧录前会提示先停止 |
| 导出环境诊断… | 白名单字段、脱敏工程名，不导出全部 env/源码 |

任务门禁：任意时刻每个工程只有一个命令任务；确认框打开期间仍占用门禁。取消 Flash 确认是
CANCELLED，不显示成功，不连接探针。

## 串口监视

- 默认 115200、8N1、UTF-8；支持文本/HEX、时间戳、暂停显示（仍继续读取）、清屏、发送 None/LF/CRLF。
- 跨 chunk UTF-8 增量解码；接收/显示有界，溢出显示丢弃计数。
- 设备拔出/权限不足/被占用/重编号显示具体错误并释放资源；不自动无限重连。
- 默认不主动切换 DTR/RTS；驱动打开时仍可能有脉冲，不能保证所有适配器无脉冲。
- 串口日志在 `.gd32/logs/`，不在构建目录内，Full Clean 不会删除。

## 无板与硬件边界

没有开发板时，以下为 **NOT_RUN**：ST-Link/CMSIS-DAP 真实烧录、真实 UART/波特率/控制线、
图形调试、板上时钟/LED。PTY 测试只证明主机串口软件路径，不等同于真实硬件。

详细已知限制见 [known-limitations.md](known-limitations.md)。
