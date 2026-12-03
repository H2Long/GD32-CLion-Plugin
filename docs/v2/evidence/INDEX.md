# V2 证据索引

所有截图来自 Xvfb `:99`（1600×1000×24）中真实运行的 CLion 262.10315.131 + 插件 JAR，
不是 HTML mockup/设计图。

| 文件 | 场景 | 日期 |
| --- | --- | --- |
| N1-native-project-list-dark.png | 欢迎页 New Project：Embedded 分组出现 GD32 | 2026-12-04 |
| N1-native-wizard-dark.png | 选中 GD32 后的原生表单 | 2026-12-04 |
| N1-native-cmake-loaded-dark.png | 原生创建后 CLion 加载 CMake，Loaded 7 new presets | 2026-12-04 |
| N3-tasks-dark.png | 四页签 + 任务树 + 构建成功 | 2026-12-04 |
| N3-settings-dark.png | 本机设置页（串口/波特率/工具摘要） | 2026-12-04 |
| N3-project-config-dark.png | 工程配置页（时钟/探针草稿） | 2026-12-04 |
| N3-output-dark.png | 输出页 + 构建日志 | 2026-12-04 |
| N5-serial-pty-dark.png | PTY 串口监视：/dev/pts/3 接收 tick，RX 计数 | 2026-12-04 |
| N6-empty-state-dark.png | 普通 CMake 工程空态（无 GD32 元数据） | 2026-12-04 |
| N6-file-new-project-dark.png | 已有工程 File → New → Project 中出现 Embedded→GD32 | 2026-12-04 |
| N6-tasks-light.png | 浅色主题任务页（最终 ZIP 干净 config） | 2026-12-04 |
| N6-tasks-light-320.png | 320 logical px 宽任务页（浅色） | 2026-12-04 |
| N7-clean-install-native-list.png | 最终 2.0.0 ZIP 干净沙箱：New Project 列表 | 2026-12-04 |
| N7-clean-install-created.png | 最终 ZIP 创建工程后 CMake 加载 | 2026-12-04 |

日志：`.intellijPlatform/sandbox/.../log_runIde/idea.log`（构建/加载/异常）。最终报告记录实际命令和退出码。
