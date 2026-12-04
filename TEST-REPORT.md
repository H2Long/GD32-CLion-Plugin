# 2.0.4 新建页面（2026-12-04）

型号搜索/最近使用、参数分栏、分组/折叠、实时创建摘要与工具设置入口已统一到两个新建入口。175 项测试全通过，Verifier Compatible；实际 IDE 点击、深色主题和硬件项 NOT_RUN。详见 [本轮报告](docs/review-20261204/WIZARD.md)。

交付：`/home/hhlong/code/gd32/deliverables/gd32-assistant-2.0.4.zip`；SHA-256 `a275f2f80a0f713ba9e5670b7bd12e525cd2d68c49d498664c427a94337b49c2`。

---

# 2.0.3 本轮验证（2026-12-04）

支持六种 F303 型号，修复两个创建入口与容量/布局投影，整理新建页面；完整集成 169 项全部通过，Verifier Compatible，最终 ZIP 沙箱加载成功。真实 GUI 点击和硬件项 NOT_RUN。见 [本轮报告](docs/review-20261204/CHIPS.md)。

交付：`/home/hhlong/code/gd32/deliverables/gd32-assistant-2.0.3.zip`；SHA-256 `b2d088b640b559d9fc11dedeaf3ab8e68151e5cf1de183bb2ecaec86d624a518`。旧版本产物已清理，以下为历史记录。

---

# 2.0.2 验证补充

`test -Pgd32Integration=true buildPlugin verifyPlugin --offline`：PASS；165 tests，0 failures/errors，0 skipped。配置页完整 GUI 点击与真机仍 NOT_RUN；[证据与边界](docs/review-20261204/SETUP-FIX.md)。

---

# 2.0.1 本轮验证（2026-12-04）

- 默认模式：165 tests，0 failures/errors，10 skipped。
- 完整集成：165 tests，0 failures/errors，0 skipped；包含真实工具链、PTY 与新增 14 项回归。
- `buildPlugin`：PASS；`verifyPlugin`：Compatible（CL-262.12573.54，5 deprecated / 8 experimental）。
- 最终 ZIP 隔离加载：PASS，CLion 262.10315.131 日志确认 2.0.1，启动阶段无 ERROR/SEVERE；timeout 结束时出现 Rider host 143 退出的 SEVERE，详见报告。
- 全部 GUI 点击、真实开发板/USB-UART/Flash：NOT_RUN。

命令、修复前失败证据、JUnit XML、验证器和加载日志见 [本轮检查报告](docs/review-20261204/REVIEW.md)。以下测试结果为历史记录。

---

# 测试报告

日期：2026-12-04（Asia/Shanghai）。状态取值：PASS / FAIL / NOT_RUN / SKIPPED。
本机没有开发板与调试探针，因此所有真实硬件项为 NOT_RUN，不用 Mock/PTY 结果替代。

## V2（2.0.0）测试汇总

| 命令 | 退出码 | 结果 |
| --- | --- | --- |
| `./gradlew test` | 0 | **151 tests, 0 failures, 10 skipped**（真实工具链/PTY 集成默认跳过） |
| `./gradlew test -Pgd32Integration=true` | 0 | **151 tests, 0 failures, 0 skipped**（真实 CMake/Ninja/Arm GCC/CTest/OpenOCD noinit、ELF 分析、清理/全清理、PTY） |
| `./gradlew compileKotlin` | 0 | V2 主源码编译通过 |
| `./gradlew buildPlugin` | 0 | `build/distributions/gd32-assistant-2.0.0.zip`（含 `lib/jSerialComm-2.11.0.jar`） |
| `./gradlew verifyPlugin` | — | 见 N7；若网络阻塞则 NOT_RUN，不再用空 failureLevel 掩盖 |
| 沙箱 GUI | — | Xvfb :99 真实 CLion 262.10315.131；原生向导/四页签/构建/串口/空态/浅色/320 宽已截图 |
| `verifyPlugin`（muted id rule） | 0 | **Compatible**（CL-262.12573.54）：5 deprecated、8 experimental、0 internal/0 compatibility problems |

V2 新增/修改的测试类：

- `TaskAvailabilityTest`：注册表唯一性、无工程/缺工具/corrupt/busy/串口门禁、size 需要 ELF。
- `TaskCoordinatorTest`（重写）：唯一终态、Flash 确认门禁、取消=CANCELLED、ELF 变化中止、
  configure 无 ELF、clean 无 cache=SKIPPED、重复任务、取消清理 busy。
- `ConfigurationTransactionTest`：两文件提交、外部修改冲突、用户同名 preset 冲突、第二文件
  失败回滚、journal 恢复。
- `DeleteManagedBuildTest`：只删受管 profile、sentinel/另一个 profile 保留、symlink 拒绝、
  v1 CMakeCache 归属、owner marker。
- `FirmwareSizeAnalyzerTest`：size/readelf/nm 解析、Flash=data+text、RAM 扣栈、不用文件大小。
- `SerialCodecTest`：UTF-8 跨 chunk、非法字节替换、HEX。
- `SerialMonitorTest`：真实 Linux PTY 双向收发、行尾 None/LF/CRLF、断开关闭、端口占用。
- `JSerialCommTransportTest`：native 库加载、缺失设备错误分类。
- `FlashMonitorOutcomeTest`：Flash 失败/取消不打开监视；监视失败保留烧录成功并标 warning。
- `CreateGd32ProjectUseCaseTest`：原生向导 host-prepared 目录、`.idea` 保留、用户文件拒绝、
  中文/空格、工具缺失可生成。
- `OutputStoreTest`：有界 ring/批量 drain/调度标志。
- `RealToolchainIntegrationTest`：原 V1 集成 + 新增 size、configure、clean、full clean 真实工具链。

### V2 验收矩阵对应

| ID | 状态 | 证据 |
| --- | --- | --- |
| V2-U01 registry/排序/未知 id | PASS | `TaskAvailabilityTest.registry…` / `TaskCoordinatorTest.unknown task id…` |
| V2-U02 树/菜单共用 availability | PASS（单元）/ 部分 GUI | `TaskAvailabilityTest`；树与 `Gd32TaskAction` 调用同一函数 |
| V2-U03 composite 一次 terminal | PASS | `TaskCoordinatorTest.sub-step success…`、`flash…finishes once` |
| V2-U04 取消确认/确认期间 Build | PASS | `TaskCoordinatorTest.cancelled flash confirmation…`、`confirmation holds the task gate…` |
| V2-U05 配置/preset 冲突/第二文件失败 | PASS | `ConfigurationTransactionTest` 四个用例 |
| V2-U06 检查当前草稿 | PASS（实现）/ GUI NOT_RUN | SettingsPage“检查当前配置”用 snapshot；未自动点击 |
| V2-U07 configure/clean 无 ELF | PASS | `TaskCoordinatorTest.configure…`、`clean…SKIPPED`；集成测试 |
| V2-U08 Full Clean 边界/symlink | PASS | `DeleteManagedBuildTest` + 集成 `full clean…` |
| V2-U09 owner/cache 不匹配 | PASS | `DeleteManagedBuildTest.v1 tree…` |
| V2-U10 size 口径 | PASS | `FirmwareSizeAnalyzerTest` + 真实 ELF 集成测试 |
| V2-U11 切 tab/refresh 不丢状态 | PASS（实现） | 页面订阅 service；无自动 GUI 断言 |
| V2-U12 wizard 两入口一致/去重 | PASS | `CreateGd32ProjectUseCaseTest`；两入口都用同一 use case |
| V2-U13 native IDE metadata | PASS | host-prepared 测试 + 沙箱 `.idea` 保留 |
| V2-U14 v1 元数据/global XML/preset | PASS | `ProjectConfigStoreTest`、`PresetManagerTest`、`ConfigurationTransactionTest` |
| V2-U15 output 高频/dispose | PASS | `OutputStoreTest`、`DefaultProcessRunnerTest` |
| V2-U16 无 marker 不猜芯片 | PASS | `TaskAvailabilityTest.no gd32 project…` + 空态截图 |
| V2-I01 原测试 | PASS | 151 tests, 0 failures |
| V2-I02 三时钟/两探针 | PASS | `RealToolchainIntegrationTest.all three clocks…` / `both probes…` |
| V2-I03 clean/rebuild/full-clean | PASS | 新增集成测试 |
| V2-I04 readelf/nm/size 真实 ELF | PASS | `size analysis matches real elf sections` |
| V2-S01 Linux PTY 双向 | PASS | `SerialMonitorTest` 真实 PTY、UTF-8 chunk |
| V2-S02 PTY 关闭/重开/有界 | PASS（关闭）/ 部分 | `device disappearance…`、`same port…`；高频未做压力 GUI |
| V2-S03 Flash 失败/取消+Monitor | PASS | `FlashMonitorOutcomeTest` |
| V2-S04 Flash 成功/Monitor 失败 | PASS | `FlashMonitorOutcomeTest` |
| V2-S05 Build+Monitor/close | PASS（实现）/ GUI NOT_RUN | SerialMonitor 独立线程/端口；关闭工程 dispose |
| V2-P01 欢迎页原生入口 | PASS | `N1-native-project-list-dark.png`、`N1-native-wizard-dark.png` |
| V2-P02 File→New→Project | PASS | `N6-file-new-project-dark.png` |
| V2-P03 原生表单/校验/取消 | PASS（表单/校验）；取消 GUI 待补 | `N1-native-wizard-dark.png`；`CreateGd32ProjectUseCaseTest` |
| V2-P04 新工程 CMake/构建 | PASS | `N1-native-cmake-loaded-dark.png`、`N3-tasks-dark.png`、集成测试 |
| V2-P05 四 tabs/任务树/搜索/禁用 | PASS（截图） | `N3-tasks-dark.png` |
| V2-P06 深/浅主题/缩放 | PASS（深/浅/320）/ 480/800 NOT_RUN | `N3-*`、`N6-tasks-light.png`、`N6-tasks-light-320.png` |
| V2-P07 未支持工程空态 | PASS | `N6-empty-state-dark.png` |
| V2-P08 未保存草稿 | PASS（实现）/ GUI 部分 | Apply/Reset/draftGuard；未自动点击三条路径 |
| V2-P09 输出停止/清屏/终态一次 | PASS（实现/单元） | `OutputPage`、`TaskCoordinatorTest` |
| V2-P10 Monitor 会话/PTY | PASS（PTY） | `N5-serial-pty-dark.png` |
| V2-P11 最终 ZIP 干净沙箱 | PASS | `N7-clean-install-native-list.png`、`N7-clean-install-created.png` |
| V2-P12 IDE 日志/verifier | 部分 | 构建/串口无插件异常；verifier 待 N7 |

### Verifier 审阅（CL-262.12573.54）

首次运行在 descriptor 阶段失败：`plugin ID 'io.github.gd32assistant.clion' should not include the word 'clion'`
（Marketplace 风格规则）。插件 ID 必须保持以兼容 1.0.0 升级，故用 `-mute TemplateWordInPluginId` 重跑；
这不是隐藏问题，ID 规则与兼容取舍已记录。

最终重跑（2.0.0，CL-262.12573.54）退出码 **0**，verdict：

```text
Compatible. 5 usages of deprecated API. 8 usages of experimental API
```

- 0 compatibility problems；0 internal API usages。
- 5 deprecated：`ToolWindowFactory.isDoNotActivateOnStart/isApplicable`（平台接口默认桥接）、
  `ProjectGeneratorPeer.getComponent()`（保留给通用向导路径）。
- 8 experimental：`ToolWindowFactory` 的 `manage/getAnchor/getIcon` 默认桥接；
  `WriteIntentReadAction`（Save All 在 CLion 262 上必需，否则 EDT 保存崩溃）。
- 报告：`build/reports/pluginVerifier/CL-262.12573.54/`，HTML + plain verdict/usage 文件。

### V2 未完成/待补

### V2 未完成/待补

- 480/800 logical px 宽截图；真实开发板硬件项。
- 真实 ST-Link/CMSIS-DAP Flash、真实 USB-UART、图形调试、板上时钟/LED：**NOT_RUN**。

---

# 测试报告

日期：2026-12-03 ~ 2026-12-04（Asia/Shanghai）。状态取值：PASS / FAIL / NOT_RUN / SKIPPED。
本机没有开发板与调试探针，因此所有硬件项目均为 NOT_RUN，不用 Mock 结果替代。

## 0. 实际执行的命令

| 命令 | 退出码 | 结果 |
| --- | --- | --- |
| `./gradlew test` | 0 | BUILD SUCCESSFUL；94 个测试，0 失败，7 个集成测试被跳过（默认关闭） |
| `./gradlew test -Pgd32Integration=true` | 0 | BUILD SUCCESSFUL；94 个测试，0 失败，0 跳过 |
| `./gradlew buildPlugin` | 0 | 生成 `build/distributions/gd32-assistant-1.0.0.zip` |
| `./gradlew verifyPlugin` | — | **NOT_RUN**：verifier 下载多 GB IDE 归档（观察到 1.3 GB + 0.8 GB 临时文件），网络过慢，约 30 分钟后中止 |
| 干净沙箱安装最终 ZIP 并启动 CLion（2026-12-04 00:27:57） | 0 | 日志 `Loaded custom plugins: GD32 Assistant (1.0.0)`，`SEVERE` 计数 0（`docs/evidence/idea-log-excerpt.txt`） |
| 普通 CMake 配置（不启用 presets）`/usr/bin/cmake -S . -B cmake-build-debug -G Ninja` | 0 | 配置并构建成功，产物 `gd32f303cc.elf`（2080 text / 8 data / 2056 bss） |
| 运行时链接冒烟：用 CLion 自带 stdlib(`util-8.jar`)+`gson` 加载插件 JAR 并调用设备库/模板/预设/识别器 | 0 | `device=GD32F303CCT6 … template files=81 preset merge=Content`（`docs/evidence/runtime-smoke.txt`） |

测试执行环境：CLion 2026.2.2 / JBR 25.0.4 / Gradle 9.8.1 / CMake 3.28.1（STM32CubeCLT）与
4.2.3（`/usr/bin/cmake`）/ Ninja 1.12.1 / Arm GNU Toolchain 14.3.1 / OpenOCD 0.12.0 /
Python 3.14.4。

## 1. 单元与 SDK 适配层（U01–U25）

| ID | 场景 | 状态 | 测试/证据 |
| --- | --- | --- | --- |
| U01 | 读取设备数据 | PASS | `DeviceRepositoryTest.bundled device matches the contract facts`（256 KiB/48 KiB/GD32F30X_HD/76 words/0x2ba01477） |
| U02 | 未知设备/非法容量/未知 schema | PASS | DeviceRepositoryTest：unknown chip、schemaVersion、flashBytes=0、stackBytes 未对齐、defaultClock、OpenOCD 容量不一致、缺 provenance、坏 JSON |
| U03 | 新目录生成 | PASS | `ProjectGeneratorTest.generates a complete project from packaged resources`（81 模板文件 + marker + presets + LICENSE） |
| U04 | 非空目录已有用户文件 | PASS | `ProjectGeneratorTest.non empty target is never touched`（原文件字节不变、无新文件） |
| U05 | 模板绝对路径/../越界/重复路径/符号链接 | PASS | `PathPolicyTest.template relative paths…` + 生成器清单校验；重复路径在模板清单解析时拒绝 |
| U06 | 生成中缺资源/IO 失败/取消 | PASS | `ProjectGeneratorTest.cancellation leaves no staging or partial project` |
| U07 | 空格和中文路径 | PASS | ProjectGeneratorTest（CJK+空格工程名）、DefaultProcessRunnerTest（cwd/环境变量含中文）、CommandPlannerTest（argv/cwd 含中文） |
| U08 | Tcl/CMake 不支持路径字符 | PASS | PathPolicyTest：`{ } ; 换行` 在工程名、目标目录、工具路径一致拒绝 |
| U09 | 工程配置可移植 | PASS | `ProjectConfigStoreTest.round trip keeps only portable values`（无 `/home`、无工具路径） |
| U10 | 预设合并 | PASS | PresetManagerTest：保留用户条目/未知字段、幂等、owner 标记 |
| U11 | 同名非插件预设/坏 JSON/schema 非 6 | PASS | PresetManagerTest 四个用例；冲突时原文件字节不变 |
| U12 | 工具检测用 Mock | PASS（超时为进程级测试） | ToolDetectorTest：缺失、非 ARM triple、CMake 3.24、缺 newlib、缺 scripts、ESP32 OpenOCD；超时/取消由 DefaultProcessRunnerTest 覆盖 |
| U13 | 设置 Apply/Cancel/Reset | **NOT_RUN** | 需要 GUI 操作；`reset/apply/isModified` 已实现，未自动化点击 |
| U14 | 命令计划 Debug/Release × 三时钟 × 两探针 | PASS | CommandPlannerTest（预设/构建目录/argv）+ PresetManagerTest（GD32_CLOCK/PROBE 投影） |
| U15 | CMake configure 失败 | PASS | `TaskCoordinatorTest.configure failure stops the build step` |
| U16 | 编译失败但有旧 ELF | PASS | `TaskCoordinatorTest.stale elf is not presented as a new build result` |
| U17 | 大量 stdout/stderr | PASS | DefaultProcessRunnerTest：40 万行、尾部 ≤ 2 MiB、无死锁 |
| U18 | 取消/超时 | PASS | DefaultProcessRunnerTest.cancellation / timeout；TaskCoordinatorTest 取消只结束本任务 |
| U19 | 同工程任务防重入 | PASS | `TaskCoordinatorTest.a second mutating task is rejected while one is running` |
| U20 | 工程 dispose | **NOT_RUN** | 面板 `dispose()` 取消任务并释放 console，未在 GUI 中自动化验证 |
| U21 | 无板检查命令追踪 | PASS | CommandPlannerTest（无 init/load/flash、HardwareEffect.NONE）+ 集成测试真实 noinit |
| U22 | Flash 确认取消 | **NOT_RUN** | 取消分支在 UI 面板中（`FlashConfirmDialog` 返回 false 时不调用 `runFlash`），未自动化 GUI；有代码路径审查 |
| U23 | Flash 确认后配置或固件变化 | PASS | `TaskCoordinatorTest.flash aborts when the elf changed after confirmation` |
| U24 | Debug Guide 路径 | PASS | DebugGuideServiceTest：profile/probe/工具缺失/不启动 server |
| U25 | 无 OpenOCD/无 GDB | PASS | ToolDetectorTest（canBuild 仍为 true）+ TaskCoordinatorTest（跳过项）+ DebugGuideServiceTest（限制说明） |

## 2. 真实工具链集成（I01–I12，`-Pgd32Integration=true`）

所有集成测试都先用插件资源生成临时工程（不直接构建参考工程），临时目录名含空格与中文。

| ID | 场景 | 状态 | 证据 |
| --- | --- | --- | --- |
| I01 | 默认 IRC8M Debug | PASS | `RealToolchainIntegrationTest.debug build then board-less check…`；ELF/HEX/BIN/MAP 均存在 |
| I02 | 默认 IRC8M Release | PASS | `release build uses its own directory` |
| I03 | IRC8M_PLL120M | PASS | `all three clock selections build and pass firmware layout` |
| I04 | HXTAL_8M_PLL120M | PASS | 同上；界面/README 提示外部晶振要求 |
| I05 | ST-Link noinit | PASS | `both probes parse their OpenOCD configuration without hardware` |
| I06 | CMSIS-DAP noinit | PASS | 同上 |
| I07 | 路径含空格与中文 | PASS | 所有集成测试的 workRoot 与工程名均含中文/空格 |
| I08 | 语法错误→修复 | PASS | `a syntax error fails the build and a fix succeeds` |
| I09 | 真工具错误路径 | PASS（检测层） | ToolDetectorTest 缺失路径不启动进程、规划器拒绝缺工具；未伪造真机错误 |
| I10 | vendor 完整性 | PASS | 集成测试运行 `scripts/verify_vendor.py`，输出 `PASS: 61 vendor files match …` |
| I11 | 产物独立性 | PASS | 生成工程中没有任何 `/home/hhlong/code/gd32` 引用；模板从 JAR 读取 |
| I12 | 运行时无网络 | **NOT_RUN** | 未在断网环境执行；代码静态检查无网络调用（无 HTTP 客户端依赖） |

证据日志（一次完整 Debug 流程）位于 `docs/evidence/`：

- `…Configure_gd32-assistant-debug.log`（CMake 配置）
- `…Build_gd32-assistant-debug.log`（Ninja 构建）
- `…CTest_gd32-assistant-debug.log`（`2/2 Test … Passed`）
- `…OpenOCD_noinit.log`（`CONFIG_PARSED_WITHOUT_HARDWARE`，`gd32f303cc.cpu`）

## 3. CLion / 插件集成（P01–P14）

| ID | 场景 | 状态 | 证据 |
| --- | --- | --- | --- |
| P01 | Gradle 与 SDK 构建 | PASS | `buildPlugin` 成功；Wrapper 9.8.1 + SHA-256；无动态版本 |
| P02 | 最终 ZIP 安装 | PASS | 干净 config/plugins 目录解压 ZIP 启动 CLion 2026.2.2，`Loaded custom plugins: GD32 Assistant (1.0.0)` |
| P03 | 菜单/工具窗口/设置 | PASS（加载）/ NOT_RUN（交互） | plugin.xml 注册无 SEVERE；Action 执行、ToolWindow 打开、设置页交互未自动点击 |
| P04 | 向导创建工程 | PASS（生成器）/ NOT_RUN（GUI） | 生成器由 U03 覆盖；对话框点击流程未自动化 |
| P05 | CLion 加载 managed presets | **NOT_RUN** | CLion 不会自动启用 presets；已让未启用 presets 的普通配置也能成功（模板 CMakeLists 兜底，命令行验证通过），但 GUI 里选择预设未自动验证 |
| P06 | 编辑能力 | **NOT_RUN** | 需要 GUI |
| P07 | 构建/检查/失败恢复 | PASS（核心）/ NOT_RUN（GUI） | TaskCoordinator 与真实工具链测试覆盖；面板按钮未自动点击 |
| P08 | 任务进行中的 UI | **NOT_RUN** | 需要 GUI |
| P09 | 关闭/重开工程 | **NOT_RUN** | 需要 GUI |
| P10 | 深浅主题/缩放 | **NOT_RUN** | 需要 GUI |
| P11 | 无硬件场景 | PASS | 检查只执行 noinit；Flash 需显式确认；测试未触发任何真实烧录 |
| P12 | IDE 日志 | PASS | 沙箱 idea.log：0 SEVERE、无插件异常 |
| P13 | SDK 验证器 | **NOT_RUN** | 网络原因中止；未伪造报告 |
| P14 | 发布 ZIP 内容 | PASS | 包含 plugin.xml、类、模板 81 文件、设备 JSON、third_party/LICENSE、manifest |

## 4. 真机（H01–H07）

全部 **NOT_RUN：没有开发板和探针**。不用 QEMU、Mock 或其他 MCU 结果替代。

| ID | 场景 | 状态 |
| --- | --- | --- |
| H01 | ST-Link 连接 | NOT_RUN |
| H02 | ST-Link Flash | NOT_RUN |
| H03 | CMSIS-DAP Flash | NOT_RUN |
| H04 | CLion 图形调试 | NOT_RUN |
| H05 | SysTick/LED | NOT_RUN |
| H06 | 三种时钟实频 | NOT_RUN |
| H07 | 异常与恢复 | NOT_RUN |

## 5. 汇总

- 单元/SDK 适配：PASS 22，NOT_RUN 3（U13、U20、U22 均为需要真实 GUI 点击的项，已在表中说明）。
- 真实工具链集成：PASS 11，NOT_RUN 1（I12 断网环境未执行）。
- CLion 集成：完整 PASS 5（P01、P02、P11、P12、P14）；部分 PASS 3（P03 加载、P04 生成器、P07 核心，
  交互部分 NOT_RUN）；NOT_RUN 6（P05、P06、P08、P09、P10、P13）。
- 真机：NOT_RUN 7。
- 结论：无硬件 MUST 项已实现并有可复现证据；GUI 自动化与 verifier 未完成，已在交付说明中明确，不声称“完整验证”。
