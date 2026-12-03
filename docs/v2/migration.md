# 从 1.0.0 迁移到 2.0.0

## 自动兼容

- 插件 ID 不变：`io.github.gd32assistant.clion`；工程标记仍为 `.gd32/project.json` schema 1。
- 全局工具设置仍为 `Settings → Tools → GD32 Assistant`，存储名 `Gd32AssistantToolchain`
  （`gd32-assistant.xml`）不变；已有 XML 字段继续读取。
- 受管 CMake 预设名不变：`gd32-assistant-debug` / `gd32-assistant-release`；用户同名且无
  owner 标记的预设仍会被视为冲突，不会被覆盖。
- 旧工程打开后，插件只读识别；不会自动重写源码、`board.h`、`main.c` 或 `vendor`。

## 新增本机状态

- 项目级 `.idea/gd32-local.xml`（或 IDE 项目状态）保存本机串口/波特率/显示偏好；不会提交到工程。
- 串口路径、工具路径不会写入 `.gd32/project.json`。
- v1 的构建目录没有所有权标记时，`清除构建目录并重新配置…` 会检查 `CMakeCache.txt` 的
  `CMAKE_HOME_DIRECTORY`；只有证明属于本工程且用户确认绝对路径后才删除。

## 行为变化

| 1.0.0 | 2.0.0 |
| --- | --- |
| 单一 GD32 页签 + 一排按钮 | 任务/设置/工程配置/输出 四个原生页签 |
| 面板自持 coordinator | 每个工程一个 `Gd32ProjectService` + 唯一 coordinator |
| Flash 取消显示成功 | Flash 确认取消 => CANCELLED，中性提示 |
| 每次 Flash 可能多次完成通知 | 每个 operation 恰好一次最终事件/通知 |
| Configure/Clean 不存在 | 新增；Configure/Clean 不要求 ELF |
| 工具检查用旧表单 | 设置页检查草稿/当前配置；Apply 才保存 |
| 仅 Tools 新建工程 | 原生 Welcome/File → New → Project 的 GD32 类型（Tools 仍保留） |
| 无串口监视 | jSerialComm 主机串口监视 + Flash 后监视 |

## 升级步骤

1. 关闭 CLion，安装 2.0.0 ZIP，重启。
2. 打开旧工程；如果提示配置损坏，用“打开 project.json”检查，不要直接覆盖。
3. 打开“任务”页确认工程已识别；必要时点“刷新”。
4. 打开“工程配置”，确认时钟/探针；点“应用”会写入两个文件并标记需要重新配置。
5. 重新构建；旧的构建目录可继续使用，或使用“清除构建目录并重新配置…”。
6. 在“设置”页选择本机串口（如需要），打开监视器验证 PTY/真实串口。

## 回滚

2.0.0 不升级 `.gd32/project.json` schema，1.0.0 仍可读取。如果回滚，只需卸载 2.0.0 并安装 1.0.0；
旧的全局工具设置和工程标记保持可用。2.0.0 可能已写入 `CMakeUserPresets.json` 的新受管预设，
1.0.0 会保留它们。
