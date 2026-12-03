# 兼容性与实测环境

## 已验证

| 项目 | 值 |
| --- | --- |
| OS | Linux x86_64（内核 7.0.0，Ubuntu 系） |
| CLion | 2026.2.2，build `CL-262.10315.131`（本地安装，`product-info.json` 确认） |
| CLion 运行时 | JBR 25.0.4+1-b508.27 |
| 插件 `since-build` / `until-build` | `262` / `262.*` |
| 插件构建 JDK | CLion JBR 25.0.4（`JAVA_HOME=<CLION_HOME>/jbr`） |
| Gradle | 9.8.1（Wrapper 固定，`distributionSha256Sum` 校验） |
| Kotlin / KGP | 2.5.0 |
| IntelliJ Platform Gradle Plugin | 2.20.1 |
| CMake | 3.28.1（STM32CubeCLT）与 4.2.3（`/usr/bin/cmake`）均验证 |
| Ninja | 1.12.1 |
| Arm GNU Toolchain | GNU Tools for STM32 14.3.1（`arm-none-eabi`，newlib + nano/nosys specs） |
| OpenOCD | 0.12.0（系统发行版，`/usr/bin/openocd`，scripts `/usr/share/openocd/scripts`） |
| Python | 3.14.4 |

## 未验证 / 不承诺

- Windows、macOS、WSL、远程开发、Fleet。
- CLion 2026.2 的其他补丁版本（`until-build="262.*"` 只是范围声明，实机只测了 262.10315.131）。
- CLion 2026.3 及以后（需要重新验证 SDK/API）。
- 其他 GD32 型号、STM32、RISC-V。
- 所有 Keil/IAR 工程迁移。
- 任何真实硬件（无板、无探针）。

## 构建其它版本

```bash
# 使用另一份本地 CLion
GD32_CLION_HOME=/path/to/clion ./gradlew buildPlugin

# 或从 IntelliJ 仓库解析指定版本
GD32_CLION_HOME= ./gradlew buildPlugin -Pgd32.clionVersion=2026.2.3
```

改动目标 IDE 后必须同步更新 `intellijPlatform.pluginConfiguration.ideaVersion` 并重新验证：
Gradle 构建成功不等于扩展点能在该 IDE 加载。

## 运行时依赖

- 插件只依赖平台模块（`com.intellij.modules.platform`）与 CLion 产品模块
  （`com.intellij.modules.clion`）。
- JSON 使用平台自带的 Gson；不额外打包 Gson、不要求 CMake 插件 API。
- Kotlin 标准库由 IntelliJ 平台提供（插件 JAR 不重复打包）。
