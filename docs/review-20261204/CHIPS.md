# 2.0.3：芯片选择与新建页面整理

用户截图中芯片下拉框被禁用，原生向导也是固定文字。本轮按用户“增加一些使用率高的型号”请求扩展为 GD32F303CBT6 / CCT6 / RCT6 / RET6 / VCT6 / VET6；容量与来源见 [参数表](../chips/README.md)。没有扩展未经适配的 F103/F4/E/RISC-V 系列。

## 修改

- 两个新建入口均可选择完整型号，默认保留 CCT6；下拉项只显示型号与封装，容量信息单列。
- 时钟和探针选项跟随设备支持列表，创建请求使用实际选择。
- 生成器在新建 staging 中按型号调整链接内存区、固件布局校验、OpenOCD Flash 容量、说明和调试脚本标题；保持厂商文件原始字节，保持原模板 ID 和固件文件路径。
- 大小分析总容量与未知符号区域按当前型号计算，烧录摘要使用项目设备；确认窗口移除固定 CCT6 标题。
- 修正目标父目录输入/浏览后预览不更新的问题，无效路径显示验证错误。
- 旧工程采用功能显式指定 CCT6，并比对链接脚本/启动文件/OpenOCD 文件，避免型号列表排序后误采用 CBT6，或把其他布局标成 CCT6。
- 未实现已有工程直接切换型号；请新建工程后迁移应用源码，不能只手改 marker。PC13 仍是可修改的 LED 示例。

## 本轮验证

`test -Pgd32Integration=true buildPlugin verifyPlugin --offline`：**169 tests，0 failures，0 errors，0 skipped**。见 `chips-build.log`、`chips-results/`。

新增 4 项测试，其中真实集成用例循环验证 6 型号 × 2 探针：真实 CMake/Ninja/Arm GCC 构建、CTest 内存和厂商完整性、OpenOCD noinit 解析、BIN 首个栈指针、Flash 配置容量、marker 与大小报告。无板解析不会初始化探针，未烧录。

Verifier：CL-262.12573.54 **Compatible**，5 deprecated / 8 experimental，沿用已审阅的平台 API，未关闭 failureLevel。见 `chips-verification-verdict.txt` 与对应 usages。

最终 ZIP 核对：descriptor 版本 2.0.3、设备索引/6 份定义、模板均在插件 JAR 中；jSerialComm 依赖随 ZIP 保留。

独立沙箱 CLion 262.10315.131 日志确认加载 GD32 Assistant 2.0.3。启动命令用 `timeout 40s` 结束，返回 124，退出时 Rider host 被 SIGTERM（143）终止并记录 SEVERE；未观察到 GD32 自身异常。证据为 `chips-ide-launch.log`、`chips-ide-load-excerpt.log`。

**NOT_RUN**：新页面真实 GUI 点击/主题和缩放验收、开发板烧录、图形调试、板上时钟/LED、真实 USB-UART。本轮沙箱加载不能代替这些项目。

归档文本日志仅移除行尾空格，以通过 Git whitespace 检查；命令、结果与错误内容保留。

## 交付

`/home/hhlong/code/gd32/deliverables/gd32-assistant-2.0.3.zip`

SHA-256：`b2d088b640b559d9fc11dedeaf3ab8e68151e5cf1de183bb2ecaec86d624a518`。

构建副本：`/home/hhlong/code/gd32/clion-plugin/build/distributions/gd32-assistant-2.0.3.zip`。

按用户要求删除上述两个产物目录中的旧版本插件 ZIP/校验文件，保留 DeepSeek 交接包。安装该 ZIP 后重启 CLion；已有工程保持原型号。

## 页面与后续功能建议

优先：型号搜索/最近使用、基础信息与高级参数分组、时钟条件就地提示、可选 LED/串口示例、受控导入已有 CMake 工程、Flash/RAM 占用条。保持 CLion 原生控件/主题与间距；避免在新建页展示实现内部模板 ID，减少重复说明。以上建议除本轮所列整理之外尚未实施。
