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
