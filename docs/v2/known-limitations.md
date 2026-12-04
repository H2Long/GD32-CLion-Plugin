# 2.0.3 已知限制与验证边界

## 硬件

- 本机没有开发板/探针，所有真实 ST-Link/CMSIS-DAP 烧录、真实 UART、图形调试、
  板上时钟/LED 均为 **NOT_RUN**。不用模拟器或 PTY 结果替代。
- `openocd-check` 的 `CONFIG_PARSED_WITHOUT_HARDWARE` 只证明配置/脚本可解析，不证明连接成功。

## 平台

- 只验证 CLion 2026.2.2 / `CL-262.10315.131` / Linux x86_64 / JBR 25。
  `until-build=262.*` 是声明，不是逐补丁验证。
- Rust/其他补丁版本、Windows/macOS 未验证。

## 芯片与模板

- 支持 GD32F303CBT6/CCT6/RCT6/RET6/VCT6/VET6，复用 F303 HD 内置模板；不做 STM32 自动转换、PinMux、任意主频时钟树、
  UART 固件代码生成、LED 引脚编辑。
- 已有工程不能直接切换芯片；只修改 marker 会使其与链接脚本不一致。新型号须新建工程。
- 固件、链接与 OpenOCD 文件仍使用历史 `gd32f303cc` 名称；以 marker 和配置页显示的完整型号为准。
- 不自动修改 `src/main.c` / `include/board.h`；用户自行编辑。
- 图形调试仍为“说明 + 手工创建配置”，不写 `.idea` 私有 run configuration。

## 任务与配置

- “清除构建目录”只支持插件受管 Debug/Release 路径；v1 无标记目录需要 CMakeCache 证明归属并
  由用户确认；不确定时拒绝删除。
- 配置事务尽力回滚两个文件；POSIX 没有跨文件原子 rename。进程崩溃留下的 journal 在下次
  刷新时恢复，但不能保证所有文件系统都支持同样的原子语义。
- 大小分析按模板链接脚本口径：Flash=text+data，RAM 静态=data+(bss-栈预留)，栈 2 KiB 单列；
  堆/动态栈/运行时峰值未测；未知段不强行归类。
- 诊断导出是白名单文本，不包含完整环境变量、源码或密码。

## 串口

- 只实现主机串口日志/收发，不实现 ESP-IDF 的 GDB stub、panic 解码、ROM 下载、DTR/RTS 自动复位。
- jSerialComm 2.11.0 的 Linux native 库随插件打包；不依赖用户安装的 Serial Port Monitor 插件。
- PTY 测试证明软件路径；真实 USB-UART 电平、真实波特率、DTR/RTS 行为未验证。
- 打开端口时驱动可能拉低 DTR/RTS；插件不主动切换，但不能保证所有适配器无脉冲。
- 不自动无限重连；设备重编号需要用户重新选择。

## 验证器

- `verifyPlugin` 需要下载 IDE 归档；若网络阻塞则标 NOT_RUN，并保留命令/原因。
- `failureLevel` 不再设为空；最终报告逐条审阅，不使用“退出码 0”代替结论。
