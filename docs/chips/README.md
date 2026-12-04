# GD32F303 型号参数来源

本目录保存 CommunityGD32Cores/platform-gd32 的固定版本板卡元数据，用于复核 F303 HD 宏、Flash/SRAM 和 OpenOCD target/DP-ID。不是厂商规格书，也不证明硬件连接或烧录成功。

固定提交：`b80521168db1afc6e59cab59ce0685014e0a8111`。
来源：https://github.com/CommunityGD32Cores/platform-gd32/tree/b80521168db1afc6e59cab59ce0685014e0a8111/boards
下载时间：2026-12-04。原文件未改动，每个 JSON 内含对应厂商产品页 URL；插件设备定义包含来源链接。

| 型号 | 封装 | Flash | SRAM | 厂商宏 / 向量 |
| --- | --- | --- | --- | --- |
| GD32F303CBT6 | LQFP48 | 128 KiB | 32 KiB | GD32F30X_HD / 76 words |
| GD32F303CCT6 | LQFP48 | 256 KiB | 48 KiB | GD32F30X_HD / 76 words |
| GD32F303RCT6 | LQFP64 | 256 KiB | 48 KiB | GD32F30X_HD / 76 words |
| GD32F303RET6 | LQFP64 | 512 KiB | 64 KiB | GD32F30X_HD / 76 words |
| GD32F303VCT6 | LQFP100 | 256 KiB | 48 KiB | GD32F30X_HD / 76 words |
| GD32F303VET6 | LQFP100 | 512 KiB | 64 KiB | GD32F30X_HD / 76 words |

本轮仅支持有现成厂商库和启动文件的这些 F303 HD 变体。F103/F4/E/RISC-V 等仍不支持；添加其他系列需要独立适配厂商库、时钟、启动向量和调试驱动。
