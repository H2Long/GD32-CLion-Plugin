# GD32 Assistant 2.0.1 检查与优化

检查日期：2026-12-04（北京时间），本轮从 12:14 开始，限时 60 分钟；12:28 完成修复与验证，随后按要求提交和推送。
源码基线：`17c10da`（2.0.0），在现有 V2 上增量修复，没有改动固件模板、芯片范围或历史交付物。

## 发现并修复

1. **烧录后监视无法启动**：项目服务在最终回调中仍带有 busy/WRITE_FLASH 状态，调用 startSerial 会被自己的门禁拒绝。现于烧录完成后清除终态门禁，再按启动时捕获、确认框显示的串口/波特率打开监视，不临时读取可能已改变的设置。
2. **串口关闭/重开的会话竞态**：旧 native read 在新会话打开后返回，会关闭新端口或污染新解码器/计数/日志。现在所有旧线程写回与清理均核对会话身份，读线程 join 移至锁外，dispose 后拒绝重新打开。
3. **HEX 丢字节**：UTF-8 前缀没有立即产生文字时，原始字节也被丢弃。现在每次接收都保留 raw，文本仍由增量解码器拼接。
4. **串口短写被当成成功**：jSerialComm writeBytes 返回值被忽略。现在按 offset 继续发送部分写入的数据，0/-1/非法长度明确报错，避免假成功。
5. **快速重开覆盖日志**：秒级同名日志会被截断。现在每个会话生成唯一日志文件。
6. **高吞吐显示与生命周期**：每 60 ms 最多取 64 块，状态也由同一个定时器合并刷新；显示严格保留最后 1 MiB，避免一次大量追加产生负数删除长度。应用后的 HEX/时间戳设置真正同步到输出页，视图释放不再擅自关闭项目服务持有的串口。
7. **IDE 取消未传递给执行器**：仅靠 Backgroundable.onCancel（在 run 返回后才触发）无法及时停止进程。现在把 ProgressIndicator 与每次任务的取消标志传到 coordinator、process watchdog 和 ELF 分析；排队任务取消、迟到取消回调也处理各自会话。
8. **监视启动错误破坏完成结果**：普通后端异常转为监视警告，保留烧录成功及已有 warning；取消、失败、超时仍不启动监视。

## 本轮验证

| 项目 | 结果 | 证据 |
| --- | --- | --- |
| 修复前定向回归 | 9 项中 5 项失败，确认不是只做推测性改动 | `before-TEST-*.xml` |
| 默认 `test --offline` | 165 tests，0 failures/errors，10 skipped | `unit.log`、`unit-results/` |
| `test -Pgd32Integration=true buildPlugin verifyPlugin --offline` | 165 tests，0 failures/errors，0 skipped；全部通过 | `integration-build.log`、`integration-results/` |
| 真实工具链 | 三时钟、两探针 noinit、Debug/Release、CTest、清理/重配置、ELF 分析通过 | 同上；没有烧录硬件 |
| Linux PTY / 串口回归 | 通过；新增跨批 HEX、旧线程、新会话、销毁、批量读取、日志、短写测试 | 同上 |
| Plugin Verifier | Compatible（CL-262.12573.54），5 deprecated / 8 experimental，0 compatibility problems | `verification-verdict.txt`；完整输出在 `integration-build.log` |
| 最终 ZIP 隔离加载 | CLion 262.10315.131 加载 GD32 Assistant 2.0.1；启动阶段无 ERROR/SEVERE；timeout 结束时有 Rider host 143 退出记录 | `ide-load-excerpt.log`、`ide-launch.log` |
| 完整 GUI 点击/新截图 | NOT_RUN，本轮仅验证沙箱加载；V2 历史截图不能代替本次交互验收 | 后续手工检查原生向导、串口高频显示、取消按钮 |
| 真实开发板/USB-UART/烧录后监视 | NOT_RUN，无开发板与探针，不用 Mock/PTY 代替 | 未执行硬件操作 |

本轮新增 14 项自动化测试。Verifier 的 5 deprecated / 8 experimental 沿用已审阅的平台 API；未关闭 failureLevel，保留原有插件 ID 规则 mute。编译警告保留，不宣称为零。
沙箱通过 `timeout 55s` 结束，启动命令返回 124；结束时 CLion 记录了 Rider host 因 SIGTERM（143）退出的 SEVERE，完整摘录保留。这是本次强制结束带来的 IDE 后端退出记录；未观察到 GD32 插件自身异常，但不宣称整份日志无 SEVERE。未替换用户已安装的插件。

## 交付

- 插件：`/home/hhlong/code/gd32/deliverables/gd32-assistant-2.0.1.zip`
- 校验：`/home/hhlong/code/gd32/deliverables/gd32-assistant-2.0.1.zip.sha256`
- SHA-256：`fc712fee2325e09a44b0b3a89c1deed739b164e7d4e636cc16321e9ce3d8f3f2`
- 构建副本：`build/distributions/gd32-assistant-2.0.1.zip`
- 安装：CLion → Settings → Plugins → Install Plugin from Disk，选择上述 ZIP 并重启。

优先后续验收：实际 GUI 操作取消与串口反复重开；有板后验证两种探针、真实 USB-UART 及烧录后监视。支持范围仍为 Linux、CLion 262、GD32F303CCT6；不宣称新增其他芯片或硬件能力。
