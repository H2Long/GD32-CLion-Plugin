# 原生 New Project 扩展点调查（CLion 262）

调查对象：本机 CLion 2026.2.2，`build.txt` = `CL-262.10315.131`，安装目录
`~/.local/share/JetBrains/Toolbox/apps/clion`，JBR 25.0.4。调查日期 2026-12-04。

结论先行：GD32 已作为真实项目类型出现在 **欢迎页 → New Project** 的
**Embedded** 分组中（STM32CubeMX、GD32、PlatformIO），右侧为原生表单；创建后 CLion
自动加载 CMake，日志显示 `Loaded 7 new presets`。实现只使用公开扩展点与 CLion 公开
基类，没有反射、没有私有类名硬编码。

## 1. 扩展点与接口（来自目标 SDK 字节码）

| 项 | 值 | 所在 JAR | 核实方式 |
| --- | --- | --- | --- |
| 扩展点 | `com.intellij.directoryProjectGenerator` | `lib/intellij.platform.lang.impl.jar`（`AbstractNewProjectStep.EP_NAME`） | class 文件 + CFR 反编译 |
| 生成器接口 | `com.intellij.platform.DirectoryProjectGenerator<T>` | `lib/intellij.platform.ide.impl.jar` | `javap` 等价 dump |
| 基类 | `com.intellij.platform.DirectoryProjectGeneratorBase<T>` | 同上 | 同上 |
| Peer 接口 | `com.intellij.platform.ProjectGeneratorPeer<T>` | 同上 | 同上 |
| CLion 基类 | `com.jetbrains.cidr.cpp.cmake.projectWizard.generators.CLionProjectGenerator<T>` | `plugins/clion/lib/modules/intellij.cidr.execution.jar` | 同上；官方 STM32/PlatformIO 插件同样继承它 |
| 原生步骤 | `com.intellij.clion.ide.core.projectWizard.CLionProjectSettingsStep<T>` | `lib/intellij.clion.ide.core.jar` | 反编译 `createAdvancedSettings()` |
| 分组逻辑 | `com.intellij.clion.ide.core.projectWizard.CLionNewProjectStep$Customization` | 同上 | 反编译 `getActions()` |

`DirectoryProjectGenerator<T>` 的必要方法：

```java
String getName();
Icon getLogo();
ValidationResult validate(String baseDirPath);
void generateProject(Project project, VirtualFile baseDir, T settings, Module module);
ProjectGeneratorPeer<T> createPeer();          // default -> empty peer
```

`ProjectGeneratorPeer<T>`：

```java
JComponent getComponent();                       // CLion 步骤实际使用 getSettingsPanel()
T getSettings();
ValidationInfo validate();
void buildUI(SettingsStep step);
boolean isBackgroundJobRunning();
```

CLion 的分组/外观路径（反编译 `CLionNewProjectStep.Customization.getActions`）：

- 只对 `CLionProjectGenerator` 实例读取 `getGroupName()`、`getGroupDisplayName()`、
  `getGroupOrder()`；其它生成器落入 `Other`。
- `CLionProjectSettingsStep.createAdvancedSettings()` 只调用 `CLionProjectGenerator.getSettingsPanel()`，
  因此 GD32 的生成器继承该基类并覆盖 `getSettingsPanel()`，比实现
  `CustomStepProjectGenerator` 更小、更符合平台既有代码。
- `ProjectSettingsStepBase` 负责位置字段、Create/Cancel、`validate()` 和
  `getPeer().getSettings()`，GD32 不重复实现这些生命周期。

## 2. 注册（plugin.xml）

```xml
<directoryProjectGenerator
    implementation="io.github.gd32assistant.wizard.Gd32ProjectGenerator"
    id="io.github.gd32assistant.nativeProject"
    order="after jetbrains.cidr.stm32cubemx"/>
```

实现类：

- `io.github.gd32assistant.wizard.Gd32ProjectGenerator`：`getName() = "GD32"`，
  `getGroupName() = "Embedded"`，`getGroupOrder() = GroupOrders.EMBEDDED.order`。
- 表单为 `Gd32WizardPeer`（芯片摘要、时钟、探针、SWD、工具摘要、工具设置入口）。
- `validate(baseDirPath)` 使用与 Tools 入口相同的 `PathPolicy`，接受中文/空格路径；
  拒绝已有用户文件的目录，但允许仅含 `.idea` 的 IDE 元数据目录。
- `getSettings()` 返回不可变 `ProjectConfig`（chip/template/clock/probe），
  两个入口因此生成相同事实。

## 3. 生命周期与目录所有权（实测）

反编译 `AbstractNewProjectStep.doGenerateProject` 的实际顺序：

1. `Files.createDirectories(location)`。
2. 若目录已有子项，弹“非空：创建新项目 / 打开已有项目”选择。
3. `ProjectManagerEx.openProject(location, options)`，即 **先打开工程**。
4. 打开后调用 `generator.generateProject(project, baseDir, settings, firstModule)`。

所以 `generateProject` 运行时目录已存在，且 `.idea` 已由 IDE 创建。为满足 04 的
“不覆盖宿主/用户文件”要求：

- `ProjectGenerator.Request.hostPreparedTarget = true`。
- `PathPolicy.validateHostPreparedTargetDirectory` 只允许空目录或仅含 `.idea` 的目录。
- 生成仍是“全部写 staging → `verifyStaging` → 预检目标全部路径 → 逐项 move 到目标”；
  任何冲突在写入前停止，失败回滚本次已 move 的顶层条目，`.idea` 永不触碰。
- 经典 Tools 入口保持 `hostPreparedTarget = false`，目标必须不存在或为空，原子 rename。

## 4. CMake 加载（实测）

仅写文件不会让已打开的工程自动获得 CMake 工作区。创建完成后调用 CLion 的 suspend 入口
（在后台线程 `runBlocking` 中执行）：

```kotlin
CMakeWorkspace.getInstance(project).linkCMakeProject(root.toFile())
```

- 类：`com.jetbrains.cidr.cpp.cmake.workspace.CMakeWorkspace`（`intellij.cmake.core.jar`）。
- 不用 `linkCMakeProjectAsync(File)`：它被 verifier 标为 internal + deprecated。
- 失败仅记录日志并保留手工 `Tools → CMake → Reload CMake Project` 回退。
- 沙箱实测：创建 `/tmp/gd32-evidence/untitled2` 后，CLion 自动出现
  `Debug | GDB`、`firmware` target、`cmake-build-debug` 与 “CMake Presets：Loaded 7 new presets”。

## 5. 沙箱验证记录

环境：Xvfb `:99` 1600×1000×24，CLion 262.10315.131，插件取自
`build/libs/gd32-assistant-1.0.0.jar`。

| 步骤 | 结果 | 证据 |
| --- | --- | --- |
| 欢迎页 New Project 列表 | Embedded 分组出现 STM32CubeMX / **GD32** / PlatformIO | `docs/v2/evidence/N1-native-project-list-dark.png` |
| 选中 GD32 | 原生表单显示芯片、模板、时钟、探针、SWD、工具摘要 | `docs/v2/evidence/N1-native-wizard-dark.png` |
| 输入 `/tmp/gd32-evidence/untitled2` 创建 | 生成 83 个文件（含 `.gd32/project.json`、CMakeUserPresets.json） | `docs/v2/evidence/N1-native-cmake-loaded-dark.png` |
| 创建后工程加载 | CMake Presets 加载 7 个预设；Debug|GDB 与 firmware target 可用 | 同上 + `log_runIde/idea.log` |
| 中文/空格路径 | 单元测试 `CreateGd32ProjectUseCaseTest` 覆盖；文件系统事实通过 | 测试报告 |
| 重复生成/`.idea` 保留 | 单元测试断言 `.idea/workspace.xml` 字节不变 | 测试报告 |
| 用户文件目录 | 单元测试断言拒绝且原文件不变 | 测试报告 |

`File → New → Project` 与欢迎页共用 `AbstractNewProjectStep`（同一
`Customization.getActions` 代码路径）。已有工程时在沙箱中稍后补截图；若该入口在
262 中由同一 action 触发，未打开工程与已打开工程只差“新窗口/当前窗口”选择。

## 6. 未使用与不采用的做法

- 不使用 `com.intellij.ide.util.projectWizard.ModuleBuilder`（属于旧向导，无法进入当前
  原生 New Project 列表）。
- 不实现 `CustomStepProjectGenerator`：仅当需要替换整个步骤（如 STM32 的 CubeMX 进程
  监控）时才必要；GD32 使用平台默认步骤即可获得原生位置/校验/Create 行为。
- 不复制 ESP-IDF/PlatformIO 的实现或图标；GD32 图标为自绘 `icons/gd32.svg`。
- 生成失败不删除 IDE 的 `.idea`；只回滚本 session 写入的路径。

## 7. 回归风险

- `CMakeWorkspace.linkCMakeProject`（suspend）是当前使用的入口；升级平台时重新运行 verifier，
  若移除则保留手工 Reload 路径并在插件日志给出提示。
- `CLionProjectGenerator` 属 CLion 产品模块而非 `com.intellij.modules.platform`；
  `plugin.xml` 已依赖 `com.intellij.modules.clion`，并在 Gradle 中显式声明
  `bundledPlugin("com.intellij.clion")`、`bundledPlugin("com.intellij.cmake")`。
- 生成后的 VFS 刷新使用 `VfsUtil.markDirtyAndRefresh` + `runWriteAction`；
  必须保持在 EDT 或正确写意图下执行（见 N2 的线程修复）。
