# 2.0.4 新建页面（2026-12-04）

型号搜索/最近使用、参数分栏、分组/折叠、实时创建摘要与工具设置入口已统一到两个新建入口。175 项测试全通过，Verifier Compatible；实际 IDE 点击、深色主题和硬件项 NOT_RUN。详见 [本轮报告](docs/review-20261204/WIZARD.md)。

交付：`/home/hhlong/code/gd32/deliverables/gd32-assistant-2.0.4.zip`；SHA-256 `a275f2f80a0f713ba9e5670b7bd12e525cd2d68c49d498664c427a94337b49c2`。

---

# 2.0.3 芯片选择（2026-12-04）

支持六种 F303 型号，修复两个创建入口与容量/布局投影，整理新建页面；完整集成 169 项全部通过，Verifier Compatible，最终 ZIP 沙箱加载成功。真实 GUI 点击和硬件项 NOT_RUN。见 [本轮报告](docs/review-20261204/CHIPS.md)。

交付：`/home/hhlong/code/gd32/deliverables/gd32-assistant-2.0.3.zip`；SHA-256 `b2d088b640b559d9fc11dedeaf3ab8e68151e5cf1de183bb2ecaec86d624a518`。旧版本产物已清理，以下为历史记录。

---

# 2.0.2 工具配置修复（2026-12-04）

根据用户截图修复首次工具配置体验、检查当前草稿与 Apply 后任务状态刷新；本机工具路径已补齐，需 IDE 重新加载。完整集成 165 项全部通过，Verifier Compatible。交付 `build/distributions/gd32-assistant-2.0.2.zip`；SHA-256 `3ea50507bd01c0711503bffb116aad46fda0b437c78d293ae2bbd251fe5d71aa`。详见 [截图问题说明](docs/review-20261204/SETUP-FIX.md)。

---

# 2.0.1 检查与修复（2026-12-04）

已修复烧录后监视门禁、串口会话竞态/HEX 丢字节/短写/日志覆盖、IDE 取消传递与显示批量刷新问题。新增 14 项测试；完整集成模式 **165 tests，0 failures，0 skipped**。最终 ZIP 在隔离 CLion 沙箱加载；Verifier **Compatible**。完整 GUI 点击与真实硬件仍 **NOT_RUN**。

交付：`build/distributions/gd32-assistant-2.0.1.zip` 与 `../deliverables/gd32-assistant-2.0.1.zip`。
SHA-256：`fc712fee2325e09a44b0b3a89c1deed739b164e7d4e636cc16321e9ce3d8f3f2`。
详见 [本轮检查报告](docs/review-20261204/REVIEW.md)。以下为 2.0.0/V1 历史记录。

---

# 实施状态（V2：N0–N7）

更新时间：2026-12-04（Asia/Shanghai）。插件版本 **2.0.0**。

## V2 里程碑

| 阶段 | 状态 | 证据 / 说明 |
| --- | --- | --- |
| N0 基线 | **完成** | 复现 V1 100 测试（7 集成跳过）；确认 Flash 取消/重复完成/门禁/配置冲突问题；修复 CLion 262 上 Save All 线程崩溃。 |
| N1 原生 New Project | **完成** | `com.intellij.directoryProjectGenerator` + `CLionProjectGenerator`；Embedded→GD32 实际出现在欢迎页；创建后 CMake 加载 7 个 presets。见 `docs/v2/native-wizard-api.md` 与 `docs/v2/evidence/N1-*`。 |
| N2 项目服务/注册表 | **完成** | 每工程唯一 `Gd32ProjectService` + `TaskCoordinator`；任务注册表、可用性、不可变快照、终态一次、输出有界。 |
| N3 四页签/任务树 | **完成** | 任务/设置/工程配置/输出四个 Content；分组树、搜索、禁用原因、空态、草稿 Apply/Reset、原生 ConsoleView。 |
| N4 配置/清理/重建/大小 | **完成** | Configure/Reconfigure/Rebuild/Clean/受控 Full Clean；真实 `size`/`readelf`/`nm` 大小分析；两文件配置事务/回滚。 |
| N5 串口与 Flash+Monitor | **完成（主机软件）/ 硬件 NOT_RUN** | jSerialComm 2.11.0；真实 Linux PTY 双向收发/关闭/重开；Flash 成功后才打开监视，失败保留烧录结果。真实 USB-UART/烧录 NOT_RUN。 |
| N6 迁移/完整路径 | **部分完成** | v1 元数据/预设兼容；普通 CMake 空态已截图；原生创建→构建已实测。浅色/320/480/800 宽与 File→New→Project 已有工程入口待补截图。 |
| N7 打包/交付 | **完成（verifier findings 已审阅）** | 2.0.0 ZIP + SHA-256；干净沙箱安装并创建工程；文档/许可/证据完成；verifier 报告归档，findings 记录在 TEST-REPORT。 |

## V2 最终产物

- 插件 ZIP：`build/distributions/gd32-assistant-2.0.0.zip`（含 `lib/jSerialComm-2.11.0.jar`）
- SHA-256：`331b34cd58997b0e738fef0380b032d8cc0a8e3c6d972cedaa6e3aa99ec82eae`
- 测试：`./gradlew test` 151 个测试，0 失败，10 跳过；`-Pgd32Integration=true` 151 个，0 失败，0 跳过
- 证据：`docs/v2/evidence/INDEX.md`
- 干净沙箱：最终 ZIP 解压到独立 plugins/config/system，欢迎页 New Project 出现 Embedded→GD32，创建后 CMake Loaded 7 new presets
- Verifier：CL-262.12573.54 **Compatible**（0 compatibility problems，0 internal API；5 deprecated + 8 experimental 已审阅）。
  descriptor 的 “id contains clion” Marketplace 规则被 `-mute TemplateWordInPluginId` 排除（插件 ID 为保持升级兼容而不改）。

## V2 下一条可执行任务

1. 补 480/800 宽截图（320 与浅色已完成）与真实开发板硬件项。
2. 升级平台时优先替换 deprecated 的 `CMakeWorkspace.linkCMakeProjectAsync`。
3. 审阅 verifier 的 experimental/deprecated findings，择机消除可避免项。

---

# 实施状态（M0–M7）

更新时间：2026-12-04（Asia/Shanghai）。插件版本 1.0.0，构建号与证据见本文件末尾。

## 里程碑

| 里程碑 | 状态 | 证据 / 说明 |
| --- | --- | --- |
| M0 工具与 SDK 侦察、最小插件 | **完成** | 锁定 CLion 2026.2.2 `CL-262.10315.131`、JBR 25.0.4、Gradle 9.8.1（wrapper + SHA-256）、Kotlin 2.5.0、IPGP 2.20.1；最小 Action + ToolWindow 在沙箱 `runIde` 中加载，日志 `Loaded custom plugins: GD32 Assistant (1.0.0)`。 |
| M1 纯模型/设备库/预设/路径策略 | **完成** | `domain/`、`template/` 实现；DeviceRepositoryTest、PathPolicyTest、PresetManagerTest、ProjectConfigStoreTest、ProjectGeneratorTest 全部通过。 |
| M2 模板资源与工程生成 | **完成** | 模板 81 文件 + `manifest.json`（size+SHA-256）随 JAR 打包；staging + 原子 rename；非空目录拒绝；取消清理；空格/中文路径；生成后真实 CMake 构建通过。 |
| M3 工具设置与环境检查 | **完成（自动化部分）** | `Settings → Tools → GD32 Assistant`、自动检测建议、逐工具只读检查（CMake ≥3.25、ARM triple、newlib/specs、OpenOCD scripts、GDB 可选）。工具检测有 Mock 单测；设置页实际点击交互未自动化（见 TEST-REPORT U13）。 |
| M4 后台流水线/控制台/构建 | **完成** | CommandPlanner 单测；DefaultProcessRunner 真实进程测试（双流、超时、取消、2 MiB 有界、大输出）；TaskCoordinator 门禁/失败传播；真实 Debug/Release 构建通过。 |
| M5 无板检查、烧录门禁、调试辅助 | **完成（硬件 NOT_RUN）** | 真实 CTest（2/2 通过）+ OpenOCD `noinit`（`CONFIG_PARSED_WITHOUT_HARDWARE`）；Flash 计划与确认摘要、ELF SHA-256 复核、取消不启动硬件；DebugGuideService 单测通过。 |
| M6 完整界面与 CLion 集成 | **部分完成** | 向导、ToolWindow、设置页、菜单已接线；最终 ZIP 装入干净沙箱 CLion 加载，0 SEVERE。CLion GUI 内的点击流程、预设手动启用、深浅主题等未自动验证（P03–P10 部分 NOT_RUN）。 |
| M7 发布检查与交付 | **完成（verifier NOT_RUN）** | 94 个测试通过（含 7 个真实工具链集成）；`buildPlugin` 产出 ZIP 并在干净沙箱加载；文档与 SHA-256 完成。Plugin Verifier 因需下载多 GB IDE 归档、网络过慢中止，记为 NOT_RUN。 |

## 最终产物

- 插件 ZIP：`build/distributions/gd32-assistant-1.0.0.zip`（584,135 字节）
- SHA-256：`d22d04c4b113395aed8ed1bf9f9c308de4c1890bd6b29ef7fc5b8960439efc6e`
- 源码：`clion-plugin/`（含 Gradle Wrapper、模板资源、测试、docs）
- 证据日志：`docs/evidence/`（一次真实 Debug 配置/构建/CTest/noinit 日志 + 沙箱加载日志摘录）

## 下一条可执行任务

1. 在真实桌面上按 README 手工走一遍 GUI 流程（新建工程 → 加载预设 → 构建/检查 → 取消），补齐 P03–P10。
2. 在网络允许时执行 `./gradlew verifyPlugin` 并归档报告（当前 NOT_RUN）。
3. 有开发板后执行 H01–H07（ST-Link/CMSIS-DAP 烧录、图形调试、三种时钟实频），本机无板，全部保持未执行。
