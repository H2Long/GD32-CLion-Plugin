# 第三方源码与来源

`gigadevice/` 是 GigaDevice 发布的 GD32F30x 固件库（CMSIS 与标准外设库）的社区镜像副本，并非从 ST 的固件库移植。

- 仓库：https://github.com/CommunityGD32Cores/GD32Firmware
- 固定提交：`4ead0d8a549820330ebb5e03907fb8bb2e6ac5b5`
- 导入范围：`GD32F30x/CMSIS/`、`GD32F30x/GD32F30x_standard_peripheral/`
- 共 61 个文件；`manifest.json` 保存上游 Git blob SHA-1，可以运行 `python3 scripts/verify_vendor.py` 校验。
- 保留每个源文件的原始版权和许可文本。GigaDevice 文件使用 BSD 三条款许可；ARM CMSIS 文件按各自头部声明授权。分发二进制时，应随附相应版权、条件及免责声明。
- 导入文件逐字节保持原样，包含厂商提供的 ARM/IAR 启动文件；实际 GCC 工程使用 `startup/` 中的适配版。
- 上游文件中版本标识存在差异；复现依据是提交和文件哈希，不将所有文件笼统标为同一版本。

芯片参数与调试组合参考：

https://github.com/CommunityGD32Cores/platform-gd32/blob/b80521168db1afc6e59cab59ce0685014e0a8111/boards/genericGD32F303CC.json

该配置用于核对 HD 分类、256 KiB Flash、48 KiB SRAM，以及 `stm32f1x` + SW-DP ID `0x2ba01477` 的调试组合；工程不依赖 PlatformIO。

构建时，CMake 从原始 `system_gd32f30x.c` 生成副本，只替换系统时钟选择行。原始厂商源码默认依赖外部晶振，工程默认改为内部 IRC8M。GNU 启动文件沿用厂商 HD 中断表，另行实现 GNU 工具链所需的 `.data` / `.bss`、VTOR 和 C 运行时初始化。
