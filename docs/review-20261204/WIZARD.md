# 2.0.4 新建页面：搜索、分组、创建摘要

## 已完成

两个入口（CLion 原生 Embedded → GD32 / Tools → 新建 GD32 工程）共用 `ProjectOptionsPanel`：

- 芯片搜索：大小写不敏感，支持型号、封装、容量与多词筛选；没有匹配时明确提示并禁止创建，不回退到旧型号。
- 最近使用：本机持久保存最近成功创建的 5 个有效型号，去重并剔除不支持型号；可直接选择，取消/生成失败不更新。新 IDE 或空历史显示“暂无最近使用记录”。
- 参数展示：Flash、RAM、封装分栏，随选择刷新。
- 页面按工程位置 → 芯片 → 时钟与探针 → 创建摘要排列；原生入口复用 CLion 自己的工程位置输入，字段监听与宿主校验都同步摘要。
- 高级参数默认折叠，显示只读内核/FPU、SWD 速率和栈预留；无假编辑入口。
- 底部摘要实时显示最终目录、完整型号/封装、时钟/晶振要求、探针；更改型号/时钟/探针/目录同步更新。
- 工具缺失直接提供“配置缺失工具…”入口，关闭设置后刷新；路径已配置与工具验证成功明确区分。
- 使用 IDE 原生分组分隔线、主题文字、缩放间距和标准控件，两个入口增加纵向滚动，适应小窗口。未添加自绘皮肤和实现内部模板说明。

最近使用由 IDE 应用级 `RecentDeviceSettings` 服务保存至 `gd32-assistant-wizard.xml`，不写工程。原有六种 F303 型号、内存投影和安全限制保留。

## 验证

`test -Pgd32Integration=true buildPlugin verifyPlugin --offline`：**175 tests，0 failures，0 errors，0 skipped**。本轮新增 6 项测试：搜索/多词/无结果、历史去重/上限/无效型号、持久状态快照、目录异常、晶振/探针/摘要、Swing 实际交互（最近使用、无结果、折叠、设置刷新和校验防递归）。原有六型号 × 两探针真实构建/无板检查亦通过。

Swing EDT 上驱动真实组件并渲染 480 / 580 / 800 宽度；已人工查看 480 与 580 预览，无摘要裁切；800 已生成。`wizard-options-*.png` 是独立 Swing 测试渲染，**不是实际 CLion 主题截图**。浅色使用测试默认外观；深色主题、原生窗口实际点击创建和设置服务跨 IDE 重启保存仍 **NOT_RUN**。历史保存/恢复由服务状态测试覆盖。

Verifier CL-262.12573.54：Compatible，5 deprecated / 8 experimental，保留原有 findings 与 failureLevel。最终 ZIP descriptor、六型号索引、新应用服务注册已核对。报告与日志在 `wizard-*` 文件、`wizard-results/`；日志归档仅去除行尾空格。

最终 ZIP 的独立 CLion 262 沙箱确认加载 2.0.4；使用 timeout 35s 限时运行，本轮日志摘录仅有加载记录，未观察到 ERROR/SEVERE。结果见 `wizard-ide-load-excerpt.log`。开发板/烧录/真实 USB-UART/图形调试仍 **NOT_RUN**；没有执行硬件写操作。

## 交付

`/home/hhlong/code/gd32/deliverables/gd32-assistant-2.0.4.zip`

SHA-256：`a275f2f80a0f713ba9e5670b7bd12e525cd2d68c49d498664c427a94337b49c2`。

构建副本：`/home/hhlong/code/gd32/clion-plugin/build/distributions/gd32-assistant-2.0.4.zip`。

旧 2.0.3 ZIP/校验文件按既有用户要求清理。DeepSeek 交接包保留。安装后重启 CLion；已创建工程保留原型号。
