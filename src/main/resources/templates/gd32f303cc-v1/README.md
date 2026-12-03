# GD32F303CCT6 固件工程

本工程由 GD32 Assistant（CLion 插件）根据 `gd32f303cc-v1` 模板生成。

- 芯片：GD32F303CCT6（Cortex-M4F，256 KiB Flash，48 KiB SRAM，LQFP48）
- 工具链：Arm GNU Toolchain（`arm-none-eabi-`）
- 构建：CMake ≥ 3.25 + Ninja；预设位于 `CMakePresets.json`，机器相关路径写入 `CMakeUserPresets.json`
- 默认时钟：IRC8M 8 MHz（不依赖外部晶振）；`PC13` 仅为示例 LED 引脚，请按实际板卡修改 `include/board.h`

## 命令行构建

```bash
cmake --preset debug
cmake --build --preset debug
ctest --preset debug --output-on-failure
```

Debug 产物：`build/debug/gd32f303cc.elf` / `.hex` / `.bin` / `.map`。
Release 使用 `release` 预设，产物在 `build/release`。

## 在 CLion 中使用

1. 用 CLion 打开本目录，等待 CMake 加载完成（若提示选择预设，请选择插件生成的
   `gd32-assistant-debug` / `gd32-assistant-release`）。
2. 构建：Build → Build Project，或使用 GD32 Assistant 工具窗口的“构建”按钮。
3. 无板检查：GD32 Assistant 工具窗口 → “无板检查”。它只做配置检查、编译和固件布局校验，
   不会连接探针，也不会写 Flash。
4. 烧录：GD32 Assistant 工具窗口 → “烧录”，确认摘要后才会执行 OpenOCD。
5. 调试：先按“调试配置说明”在 CLion 中创建 OpenOCD Download & Run（或 Embedded GDB Server）配置。

## OpenOCD

- 探针配置：`openocd/stlink.cfg`、`openocd/cmsis-dap.cfg`（由 `GD32_PROBE` 选择）
- 芯片配置：`openocd/gd32f303cc.cfg`，使用 `target/stm32f1x.cfg` 与 SW-DP ID `0x2ba01477`
- 无板配置解析：`cmake --build <build-dir> --target openocd-check`（`-c noinit`，不连接硬件）
- 烧录目标：`cmake --build <build-dir> --target flash`

`GD32_CLOCK` 可取 `IRC8M`、`IRC8M_PLL120M`、`HXTAL_8M_PLL120M`。
选择 `HXTAL_8M_PLL120M` 前，请确认目标板上确有 8 MHz 晶振。

## 说明

- 模板来自 CommunityGD32Cores/GD32Firmware 固定提交，厂商源码逐字节保留；
  来源、许可证和哈希见 `third_party/README.md`、`third_party/LICENSE` 与 `third_party/manifest.json`。
- 本工程不包含任何“已在某台机器上验证通过”的历史报告；请以本机实际构建结果为准。
- 未接开发板时，硬件相关步骤一律未验证。
