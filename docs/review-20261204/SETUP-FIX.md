# 2.0.2：截图中的工具未配置问题

用户截图中的 GD32 工程已识别，但 CMake/Ninja/Python/Arm GCC 字段均为空，因此门禁禁止构建。本机工具实际已安装；用户 CLion 配置目录当时没有 gd32-assistant.xml。

已处理：

- 核对本机 CMake 4.2.3、Ninja 1.13.2、Python 3.14.4、Arm GCC target=arm-none-eabi、OpenOCD 0.12.0。
- 将已验证路径补入本机 `~/.config/JetBrains/CLion2026.2/options/gd32-assistant.xml`，只补空字段，未替换已安装插件或关闭正在使用的 CLion。重新加载 IDE 配置或重启后读取；若当前会话未加载磁盘变化，使用下面的设置流程。
- 2.0.2 首次进入空白工具设置时自动填入检测建议；仍需用户点击 Apply 才保存，不覆盖已有值。
- 修复全局设置“检查环境”检查旧的已保存值的问题：现在检查当前表单草稿。
- Apply 后刷新已打开工程的任务状态，避免保存成功后仍显示缺工具。
- 缺工具提示提供“打开工具设置”入口；关闭设置页后忽略异步回调，避免更新已释放控件。

操作：安装 `gd32-assistant-2.0.2.zip` 后重启 CLion；如仍需配置，点击构建提示中的“打开工具设置”，确认自动检测的路径，检查当前配置，点击 Apply。

验证：`test -Pgd32Integration=true buildPlugin verifyPlugin --offline` 全部通过；165 tests，0 failures/errors，0 skipped。Verifier：Compatible（CL-262.12573.54，5 deprecated / 8 experimental）。日志与 XML 为 `setup-fix-build.log`、`setup-fix-results/`、`setup-*-usages.txt`、`setup-verification-verdict.txt`。

边界：真实 GUI 点击“自动检测→检查→Apply→构建”和开发板烧录仍 NOT_RUN，不能用编译或历史截图替代。本轮独立沙箱仅用于确认最终 ZIP 加载；日志另行保留。

交付：`/home/hhlong/code/gd32/deliverables/gd32-assistant-2.0.2.zip`。
SHA-256：`3ea50507bd01c0711503bffb116aad46fda0b437c78d293ae2bbd251fe5d71aa`。
本机工具配置不提交到远程仓库。

独立沙箱日志确认 GD32 Assistant 2.0.2 已加载。35 秒 timeout 退出返回 124，并产生预期的 Rider host SIGTERM（143）记录；不是完整 GUI 点击验证。
