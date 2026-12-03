#!/usr/bin/env python3
"""Build the plugin's bundled project template from the frozen reference firmware.

The template is a copy, never a reference to the development machine: every file is copied into
src/main/resources/templates/<template-id>/ and recorded with size + SHA-256 so the plugin can
verify it at generation time and tests can prove the bytes are intact.

Usage:
    python3 tools/sync_template.py --reference ../gdtest
"""
import argparse
import hashlib
import json
import shutil
from pathlib import Path

TEMPLATE_ID = "gd32f303cc-v1"
TEMPLATE_VERSION = "1.0.0"

# Explicit list: everything a generated project needs, and nothing from the development machine.
TOP_LEVEL = [
    "gitignore",
    "CMakeLists.txt",
    "CMakePresets.json",
    "README.md",
    "cmake/arm-none-eabi.cmake",
    "debug/gd32f303cc.gdb",
    "include/board.h",
    "include/gd32f30x_libopt.h",
    "ld/gd32f303cct6.ld",
    "openocd/gd32f303cc.cfg",
    "openocd/stlink.cfg",
    "openocd/cmsis-dap.cfg",
    "scripts/generate_startup.py",
    "scripts/verify_firmware.py",
    "scripts/verify_vendor.py",
    "src/main.c",
    "startup/startup_gd32f30x_hd.S",
    "third_party/manifest.json",
    "third_party/README.md",
    "third_party/LICENSE",
]

GENERATED_README = """# GD32F303CCT6 固件工程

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
"""

GENERATED_GDB = """# GD32F303CCT6 调试脚本（需先用 OpenOCD 在本机 3333 端口启动 GDB server）
#
# 用法（ELF 请使用当前 profile 的实际路径）：
#   arm-none-eabi-gdb build/gd32-assistant/debug/gd32f303cc.elf -x debug/gd32f303cc.gdb
#
# 注意：
#   * 连接目标前，确认 OpenOCD 已使用 openocd/<probe>.cfg 启动。
#   * 下面的 load 会写入目标 Flash，仅在确认接线与探针后手动取消注释。
#   * 不要把加载到 arm-none-eabi-gdb 的 ELF 换成别的 profile 或别的芯片。

target extended-remote localhost:3333
monitor reset halt

# load              # 取消注释即写入 Flash（擦写应用固件）
# monitor reset halt

tbreak main
continue
"""

GENERATED_LICENSE = """本目录中的第三方源代码沿用其上游许可证，以下为随本模板分发的许可证说明。

## GigaDevice GD32F30x 固件库（CMSIS 与标准外设库）

Copyright (c) 2020, GigaDevice Semiconductor Inc.
保留所有权利。

在满足以下条件的前提下，允许以源代码和二进制形式重新分发和使用，无论是否经过修改：

1. 源代码的重新分发必须保留上述版权声明、本条件列表和以下免责声明。
2. 二进制形式的重新分发必须在随分发提供的文档和/或其他材料中复制上述版权声明、
   本条件列表和以下免责声明。
3. 未经特别事先书面许可，不得使用版权持有者或贡献者的名称来认可或推广源自本软件的产品。

本软件由版权持有者和贡献者“按原样”提供，不提供任何明示或暗示的保证，
包括但不限于对适销性和特定用途适用性的暗示保证。在任何情况下，版权持有者或贡献者
均不对任何直接、间接、偶然、特殊、惩罚性或后果性损害（包括但不限于替代商品或服务的采购、
使用、数据或利润的损失，或业务中断）承担责任，无论其如何引起，也无论基于何种责任理论，
无论是合同、严格责任还是侵权（包括疏忽或其他），即使已被告知此类损害的可能性。

## ARM CMSIS Cortex-M4 核心外设访问层

Copyright (c) 2009 - 2014 ARM LIMITED
保留所有权利。

在满足以下条件的前提下，允许以源代码和二进制形式重新分发和使用，无论是否经过修改：

1. 源代码的重新分发必须保留上述版权声明、本条件列表和以下免责声明。
2. 二进制形式的重新分发必须在随分发提供的文档和/或其他材料中复制上述版权声明、
   本条件列表和以下免责声明。
3. 未经特别事先书面许可，不得使用 ARM 或贡献者的名称来认可或推广源自本软件的产品。

本软件由版权持有者和贡献者“按原样”提供，不提供任何明示或暗示的保证，
包括但不限于对适销性和特定用途适用性的暗示保证。在任何情况下，版权持有者或贡献者
均不对任何直接、间接、偶然、特殊、惩罚性或后果性损害承担责任，无论其如何引起，
也无论基于何种责任理论，无论是合同、严格责任还是侵权（包括疏忽或其他）。

## 来源

- https://github.com/CommunityGD32Cores/GD32Firmware
- 固定提交：4ead0d8a549820330ebb5e03907fb8bb2e6ac5b5
- 逐文件 Git blob SHA-1 记录见 third_party/manifest.json
"""


def transform(relative: str, data: bytes) -> bytes:
    """Apply the documented template-only edits; vendor files are never rewritten."""
    text = data.decode("utf-8")
    if relative == "gitignore":
        # Task logs live inside the project; keep them out of version control.
        text = text.rstrip("\n") + "\n.gd32/logs/\n"
        return text.encode("utf-8")
    if relative == "CMakeLists.txt":
        # Make a plain "open as CMake project" also configure with the Arm toolchain, without
        # changing the vendor library or the preset-based workflow. CLion does not enable the
        # presets automatically, so the default profile must not fall back to the host compiler.
        old_head = """cmake_minimum_required(VERSION 3.24)
project(gd32f303cc_demo VERSION 1.0 LANGUAGES C ASM)"""
        assert old_head in text, "unexpected CMakeLists.txt content"
        new_head = """cmake_minimum_required(VERSION 3.24)

# Configure with the Arm GNU toolchain even when an IDE opens this project without the provided
# presets (the presets stay the recommended, explicit path for reproducible builds).
if(NOT CMAKE_TOOLCHAIN_FILE AND NOT CMAKE_CROSSCOMPILING)
    include("${CMAKE_CURRENT_SOURCE_DIR}/cmake/arm-none-eabi.cmake")
endif()

project(gd32f303cc_demo VERSION 1.0 LANGUAGES C ASM)"""
        text = text.replace(old_head, new_head)
        return text.encode("utf-8")
    if relative == "CMakePresets.json":
        # Presets schema v6 requires CMake >= 3.25; the reference project declared 3.24.
        assert '"minor": 24' in text, "unexpected CMakePresets.json content"
        return text.replace('"minor": 24', '"minor": 25').encode("utf-8")
    if relative == "cmake/arm-none-eabi.cmake":
        # GDB must be optional: firmware builds without a debugger (contract 03-FIRMWARE-CONTRACT §4).
        old = "foreach(_tool IN ITEMS ar ranlib objcopy objdump size nm readelf gdb)"
        assert old in text, "unexpected toolchain file content"
        new = (
            "# GDB is optional: firmware builds without a debugger. The plugin checks it separately\n"
            "# for the debug guide.\n"
            "foreach(_tool IN ITEMS ar ranlib objcopy objdump size nm readelf)"
        )
        text = text.replace(old, new)
        text += (
            "\nfind_program(CMAKE_GDB arm-none-eabi-gdb HINTS \"${_arm_bin}\")\n"
            "if(NOT CMAKE_GDB)\n"
            "    message(STATUS \"arm-none-eabi-gdb not found; firmware builds, debugging needs it\")\n"
            "endif()\n"
        )
        return text.encode("utf-8")
    return data


def copy_file(source: Path, target: Path, relative: str) -> None:
    # `.gitignore` is stored as `gitignore`: Gradle's resource processing drops dotfiles, so the
    # name is restored when the project is generated.
    source_relative = ".gitignore" if relative == "gitignore" else relative
    data = transform(relative, (source / source_relative).read_bytes())
    destination = target / relative
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes(data)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--reference", required=True, help="reference-firmware directory")
    parser.add_argument("--output", default=None, help="template output directory")
    args = parser.parse_args()

    reference = Path(args.reference).resolve()
    if not (reference / "third_party/manifest.json").is_file():
        raise SystemExit(f"not a reference firmware tree: {reference}")

    root = Path(__file__).resolve().parents[1]
    output = Path(args.output) if args.output else root / "src/main/resources/templates" / TEMPLATE_ID
    if output.exists():
        shutil.rmtree(output)
    output.mkdir(parents=True)

    files = []
    for relative in TOP_LEVEL:
        if relative in ("README.md", "debug/gd32f303cc.gdb", "third_party/LICENSE"):
            continue  # generated below
        copy_file(reference, output, relative)
        files.append(relative)

    vendor_root = reference / "third_party/gigadevice"
    for path in sorted(vendor_root.rglob("*")):
        if path.is_file():
            relative = str(path.relative_to(reference))
            copy_file(reference, output, relative)
            files.append(relative)

    generated = {
        "README.md": GENERATED_README,
        "debug/gd32f303cc.gdb": GENERATED_GDB,
        "third_party/LICENSE": GENERATED_LICENSE,
    }
    for relative, content in generated.items():
        destination = output / relative
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(content, encoding="utf-8")
        files.append(relative)

    entries = []
    for relative in sorted(set(files)):
        data = (output / relative).read_bytes()
        entries.append({
            "path": relative,
            "size": len(data),
            "sha256": hashlib.sha256(data).hexdigest(),
        })

    manifest = {
        "templateId": TEMPLATE_ID,
        "version": TEMPLATE_VERSION,
        "files": entries,
    }
    (output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    total = sum(e["size"] for e in entries)
    print(f"template {TEMPLATE_ID} {TEMPLATE_VERSION}: {len(entries)} files, {total} bytes -> {output}")


if __name__ == "__main__":
    main()
