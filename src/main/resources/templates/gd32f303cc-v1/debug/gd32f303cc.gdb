# GD32F303CCT6 调试脚本（需先用 OpenOCD 在本机 3333 端口启动 GDB server）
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
