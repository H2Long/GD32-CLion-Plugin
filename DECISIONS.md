# 2026-12-04：统一创建体验（2.0.4）

- 两个创建入口复用 ProjectOptionsPanel 和 ProjectWizardModel，减少 UI/校验分叉。参考成熟嵌入式向导的分组、渐进展示与创建摘要，使用 CLion TitledSeparator、主题颜色和原生 Swing 控件。
- 搜索按完整型号/封装/容量多词匹配；无匹配时不回退历史芯片。原生宿主提前读取设置时返回可被校验拒绝的空型号，避免向导抛异常。
- 最近使用最多 5 个有效型号，只在文件生成成功后更新应用级设置；取消和失败不写。历史仅用于快捷选择，默认型号仍 CCT6。
- 高级参数只读，默认折叠；不提供尚无实现的可编辑内核、SWD 或栈字段。工具状态只表示路径配置，真实工具可用性仍由环境检查验证。
- CLion 原生入口使用宿主目录字段，通过字段监听和 validate(baseDirPath) 同步摘要；自定义对话框使用目标父目录 + 工程名。相同目录不触发刷新，避免校验回调递归。

---

# 2026-12-04：用户授权常用型号扩展（2.0.3）

- 原单芯片范围由用户“增加一些使用率高的型号”请求扩展。先支持有固定厂商库和 HD 启动文件的六个 F303 变体；不推测其他系列兼容性。来源与内存表见 docs/chips/README.md。
- 资源索引枚举明确型号，两个创建入口选择完整 DeviceDefinition；默认仍为 CCT6。生成器拒绝未知型号与配置不一致，不静默回退。
- 共享不可变模板先验哈希，随后只在新建 staging 内投影链接脚本、布局检查、OpenOCD Flash 容量和说明；不改厂商源码。保留模板 ID、产物和 target 文件名，避免破坏已有项目和命令规划。投影锚点缺失即失败并清理 staging。
- 大小分析和烧录摘要使用当前 DeviceDefinition。已有工程保持原型号，切换芯片需新建工程；不提供仅修改 marker 的入口。
- 所有硬件项保持 NOT_RUN；无板配置解析不能证明烧录可用。

---

# 2.0.2 配置交互

首次空配置自动检测只填草稿，检查使用草稿，Apply 才保存并刷新工程状态；已有工具路径不会被建议覆盖。设置页释放后忽略后台回调。工具缺失提示直接提供设置入口。见 [截图修复](docs/review-20261204/SETUP-FIX.md)。

---

# 2.0.1 增量修复决策（2026-12-04）

- 保留 V2 架构与支持范围；按实际缺陷修复，不新增占位功能。
- 烧录终态先清除运行门禁，再打开已经捕获并在确认框显示的串口参数；监视失败不抹掉烧录成功。
- native read 可延迟返回，所有写回与清理必须核对 SerialSession 身份；join 不持有会话锁。
- 二进制 raw 与 UTF-8 解码独立保留；原生写入按实际返回长度推进，失败明确报告。
- IDE ProgressIndicator 直接参与运行中取消判断；回调只处理自己的任务，防止迟到取消污染下一次运行。
- 串口数据与状态每 60 ms 合并刷新，每次最多 64 块；项目服务拥有会话，视图不拥有它。

依据及验证边界见 [本轮检查报告](docs/review-20261204/REVIEW.md)。以下为历史决策。

---

# 实施决策与证据

本文件记录版本选择、API 依据和重要取舍。所有版本均为固定值，不使用动态版本。

## V2 增量决策（2026-12-04）

### A1. 原生 New Project 的真实扩展点

- EP：`com.intellij.directoryProjectGenerator`；接口
  `com.intellij.platform.DirectoryProjectGenerator<T>`。
- 继承 CLion 的 `CLionProjectGenerator<T>`，返回 `getGroupName()="Embedded"`、
  `GroupOrders.EMBEDDED`，因此与 STM32CubeMX/PlatformIO 同组。
- 产品路径只调用 `getSettingsPanel()`/`getSettings()`/`validate()`；不实现
  `CustomStepProjectGenerator`，避免复制整个原生步骤。
- 生命周期：CLion 先创建/打开目录，再调用 `generateProject`；因此生成器使用
  `hostPreparedTarget=true`，只添加不存在的路径，`.idea` 永不触碰；冲突预检 + 失败回滚。
- 创建后在后台线程用 suspend `CMakeWorkspace.linkCMakeProject(file)` 加入 CMake 工作区
  （不使用被标记为 internal/deprecated 的 async 重载）；失败仅记录并保留手工 Reload 路径。
- 详细证据/反编译结论：`docs/v2/native-wizard-api.md`。

### A2. 唯一项目执行权威

- `Gd32ProjectService` 为 projectService；持有唯一 `TaskCoordinator`、不可变 `ProjectSnapshot`、
  `OutputStore`、`SerialMonitor`、本机设置。
- 页面只 subscribe/unsubscribe；切换页签/关闭页面不取消正在运行的任务。
- `TaskRegistry` 固定顺序；`TaskAvailability` 由 snapshot 纯函数计算；树/菜单/快捷键/
  工具栏都经 `Gd32TaskDispatcher`，不能绕过禁用原因。

### A3. 终态与门禁

- `TaskCoordinator.run()` 在 finally 中恰好一次 `onFinished`；子步骤不产生终态。
- Flash 确认在 coordinator 线程内通过回调请求，确认期间 `busy=true`；取消确认 => CANCELLED。
- 确认后再比对 ELF SHA-256；变化则中止，不写入。
- 配置/清理/分析可成功而没有 ELF；只有 `producesFirmware` 任务验证产物。

### A4. 受管构建删除

- 路径只由 `CommandPlanner` 推导；只允许精确的
  `<root>/build/gd32-assistant/{debug|release}`。
- 检查工程内边界、路径组件无 symlink、目录非 root/projectRoot/home。
- 优先读取 `.gd32-build-owner.json`；v1 无标记时仅当 `CMakeCache.txt` 的
  `CMAKE_HOME_DIRECTORY` 等于工程根且用户确认绝对路径才删除。
- 删除不跟随 symlink，不触碰另一个 profile、源码或 sentinel。

### A5. 大小分析口径

- 使用配置工具链的 `arm-none-eabi-size`/`readelf`/`nm`，不把 ELF 磁盘大小当 Flash。
- Flash 已分配 = text + data（data 初值在 Flash）；RAM 静态 = data + (bss - stack_reservation)；
  栈 2 KiB 单列；堆/动态栈未测。
- `.stack_reservation` 从 bss 静态中扣除，避免重复计数；Top 符号按地址归段，未知保留。

### A6. 两文件配置事务

- 先重读并比较 hash，外部修改 => Conflict，草稿保留。
- 预检 preset 冲突/版本/JSON，再写 journal + 两个 backup + 临时文件 + rename。
- 第二个 rename 失败会恢复第一个文件；启动/刷新时 `recoverIfNeeded` 处理中断事务。
- 不宣称跨文件原子；文档明确 POSIX 限制。

### A7. 串口后端与许可

- `SerialTransport` 抽象；生产用 jSerialComm **2.11.0**（Apache-2.0 双许可选项），
  Linux x86_64 native 随 JAR 打包（ZIP `lib/jSerialComm-2.11.0.jar`）。
- 不依赖 CLion Serial Port Monitor 插件内部类，不依赖用户安装的 ESP 插件。
- `IncrementalTextDecoder` 跨 chunk 解码 UTF-8；显示/日志/队列有界；暂停显示仍读取。
- 全局 `SerialPortRegistry` 防止两个窗口抢同一端口；dispose 关闭端口/线程/日志。
- PTY 测试仅证明主机软件路径；真实 USB-UART 标 NOT_RUN。

### A8. UI 与线程

- 四个标准 Content，不嵌套同名大页签；页面用 Swing/IntelliJ 原生组件与主题色。
- 输出页用原生 `ConsoleView` + 60ms 批量 drain；串口在独立 `SerialPanel`，不混入构建 stdout。
- Save All 在 EDT + `WriteIntentReadAction` 中执行；CLion 262 上从后台直接调用会死锁/抛
  write-intent 异常（已用沙箱线程 dump 定位并修复）。

### A9. 版本

- 插件版本 2.0.0；插件 ID/工程 schema/预设 owner/全局设置名保持不变。
- 本轮不新增 MCU/内核支持；仍为 GD32F303CCT6 + 内置模板。

---

# 实施决策与证据

本文件记录版本选择、API 依据和重要取舍。所有版本均为固定值，不使用动态版本。

## 1. 工具链与 SDK 版本

| 项目 | 选定值 | 依据 |
| --- | --- | --- |
| CLion | 2026.2.2，build `CL-262.10315.131` | 本机 `<CLION_HOME>/product-info.json`；`<CLION_HOME>/build.txt` |
| CLion 运行时 | JBR 25.0.4+1-b508.27 | `<CLION_HOME>/jbr/release` 的 `JAVA_VERSION` / `IMPLEMENTATION_VERSION` |
| IDE 最低 Java | 25 | `product-info.json` 的 `minRequiredJavaVersion: 25` |
| 开发用 Gradle | **9.8.1** | Wrapper 固定；`gradle-wrapper.properties` 含 `distributionSha256Sum=dce76f55f8e251a3a1f130eb120f30b3d271de2b76c9b0729d316b5a1b6dc01f`；本地下载后实际 SHA-256 相同 |
| Kotlin Gradle Plugin | **2.5.0** | Kotlin 官方兼容表（2026-11-16 更新）：KGP 2.5.0 与 Gradle 8.14–9.8.1 完全兼容；未选 Gradle 9.9.3 是因为它超出该范围 |
| IntelliJ Platform Gradle Plugin | **2.20.1** | Gradle Plugin Portal 当前 release；官方文档要求 Gradle ≥ 9.0、运行 JDK ≥ 17；提供 `local(path)` 与 `clion(version)` 两个入口 |
| Gson | 平台自带 `intellij.libraries.gson.jar`；测试用 `com.google.code.gson:gson:2.11.0` | CLion 安装目录 `lib/` 中存在该 jar；主代码不额外打包 Gson，避免与平台重复 |
| JUnit | 4.13.2 | IPGP 文档示例使用的纯 JVM 测试框架 |

Gradle 运行 JDK = JBR 25；`compileJava`/`compileKotlin` 的 JVM target 由 IPGP 依据目标 IDE 推导
（本机为 25，两个任务一致）。没有额外 provision toolchain，也没有把 Gradle 改到别的 JDK。

### 为什么使用本地 CLion SDK

`GD32_CLION_HOME` 指向已安装的 CLion 时使用 `intellijPlatform { local(path) }`，与目标 IDE 的
补丁版本完全一致，也避免下载数 GB 的安装包。未设置时回退到 `clion("2026.2.2")`。`gradle.properties`
不包含任何个人绝对路径；`local.properties` 被 `.gitignore` 忽略。

## 2. plugin.xml 与依赖

- 插件 ID：`io.github.gd32assistant.clion`；名称 `GD32 Assistant`；版本 `1.0.0`。
- `since-build="262"`、`until-build="262.*"`（只验证了 262.10315.131）。
- `<depends>com.intellij.modules.platform</depends>`：所有 Action、ToolWindow、Settings、
  PersistentStateComponent、ConsoleView、GeneralCommandLine 都来自通用平台。
- `<depends>com.intellij.modules.clion</depends>`：模块 id 取自
  `<CLION_HOME>/plugins/clion/lib/clion.jar` 的 `META-INF/plugin.xml`（`<module value="com.intellij.modules.clion"/>`）。
- 没有声明 CMake/CTest 插件依赖：插件不调用 CLion 的 CMake 模型 API，只调用外部
  `cmake`/`ctest` 程序，由用户或 CLion 自行加载 presets。

## 3. 公开 API 使用与替代方案

| 需求 | 采用 | 备注 |
| --- | --- | --- |
| 菜单/工具窗口/设置 | `AnAction`（+`getActionUpdateThread`）、`ToolWindowFactory`、`Configurable`、`applicationConfigurable` | 均通过扩展点注册；沙箱中实际加载 |
| 持久化 | `PersistentStateComponent` + `@State(storages=[Storage("gd32-assistant.xml")])` 的 `applicationService` | 全局工具路径；工程配置写 `.gd32/project.json` |
| 外部进程 | `GeneralCommandLine`（argv 列表、工作目录、环境、字符集）+ `createProcess()`，自建 stdout/stderr 读取线程、超时看门狗、`destroy`/`destroyForcibly` | 不使用 shell 拼接；`GeneralCommandLine` 是 IntelliJ 公开进程 API；自建读流是为了有界缓冲与可取消，且纯 JVM 测试可运行 |
| 控制台 | `TextConsoleBuilderFactory`（`com.intellij.execution.filters`）+ `ConsoleView` | 输出经队列在 EDT 批量刷新，避免阻塞 UI |
| 后台任务/取消 | `Task.Backgroundable` + `ProgressIndicator` + 自有取消标志 | 取消只终止插件自己启动的进程树 |
| 文件选择 | `FileChooser.chooseFiles` + `FileChooserDescriptor` | 自行组合 `PathInputField`，不依赖易变的 `TextFieldWithBrowseButton` 辅助方法 |
| 打开工程 | `ProjectUtil.openOrImport(String, Project?, Boolean)` | 生成后由用户选择是否在当前窗口打开 |
| 通知 | `NotificationGroupManager` + 插件内 `notificationGroup` | 不使用系统托盘等私有通道 |

明确**没有**使用：反射、`.idea/workspace.xml` 写操作、`pkill`、shell 字符串、CMake 私有 API、
`Files.readAllBytes` 处理未知大小日志（日志为流式写入 + 2 MiB 内存尾部）。

## 4. 数据与文件格式

- 设备定义：`src/main/resources/devices/gd32f303cct6.json`（schemaVersion 1），加载时逐字段
  校验并把 03 文档中的事实写成单元测试。
- 工程标记：`.gd32/project.json`，仅 6 个可移植字段，不含 home、工具路径或 SDK 路径。
- 预设：`CMakeUserPresets.json`，schema 版本 6（CMake ≥ 3.25），插件条目写在
  `configurePresets` / `buildPresets` / `testPresets`，并以 `vendor."io.github.gd32assistant/1.0".managed=true`
  标记所有权。合并规则：
  1. 保留所有非插件条目、未知字段与其他用户预设；
  2. 同名且无标记 → 冲突，拒绝写入，原文件字节不变；
  3. 文件版本不是 6 → 拒绝自动合并并提示手工迁移；
  4. 内容不变 → 不写文件；变化 → 临时文件 + `ATOMIC_MOVE`，写前保留一次 `.bak`；
  5. 幂等：第二次合并不产生差异。
- 工具路径只在 `CMakeUserPresets.json` 的 cacheVariables 中出现；未配置的 OpenOCD 不写入空路径。
- 模板清单：`templates/gd32f303cc-v1/manifest.json`，逐文件 `size` + `sha256`，生成时校验。

## 5. 模板处理决策

- 生成器只从 JAR 读取模板，运行时不需要参考工程目录。
- 参考工程的 `CMakePresets.json` 声明 3.24，但使用 presets v6；模板副本改为 3.25（与 03 文档要求一致）。
- 参考 toolchain 把 `gdb` 放在 `REQUIRED` 列表；模板副本移除它并单独 `find_program`，保证“无 GDB
  也能构建”。调试辅助单独检查 GDB。
- `.gitignore` 在构建产物中会被 Gradle 资源处理丢弃（实测 `build/resources/main/templates/.../.gitignore`
  不存在），因此模板内以 `gitignore` 存储，生成时映射为 `.gitignore`（`ProjectGenerator.outputPathFor`）。
- 模板 README 与 `debug/gd32f303cc.gdb` 重写为面向生成工程的说明，不再指向原机器的 `build/debug`。
- 不打包参考工程的 `.git/`、`.idea/`、`build/`、`CMakeUserPresets.json`、`docs/verification.md`。

## 6. 路径策略

支持空格和中文；拒绝 `{`、`}`、`;`、换行、NUL（会破坏 CMake 列表或模板中 Tcl
`program {ELF}`），并在向导、工程设置、工具设置、模板清单四个入口使用同一套 `PathPolicy`。
路径用 `Path`/argv 传递，不做任何 shell 转义；也没有 `replace(" ", "\\ ")` 之类全局替换。

## 7. 已知取舍

- 自动创建 CLion run configuration：没有找到可验证的公开 API，按交接包要求降级为
  “调试配置说明 + 复制参数”，不写 `.idea`。
- 烧录复用模板 `flash` target（内部 `program {ELF} verify reset exit`），不实现自制算法。
- Flash 前重新构建并比对用户确认时的 ELF SHA-256；不一致立即中止，不会静默下载别的 ELF。
- 项目识别只认插件标记 + 关键模板文件，不把任意 CMakeLists 当成 GD32 工程；已有模板工程需要
  用户点击“采用为 GD32 工程”才会写入标记。
