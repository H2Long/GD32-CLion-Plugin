package io.github.gd32assistant.ide

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.ProjectManager
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import io.github.gd32assistant.domain.PathPolicy
import io.github.gd32assistant.domain.ValidationIssue
import io.github.gd32assistant.execution.DefaultProcessRunner
import io.github.gd32assistant.tools.AutoDetect
import io.github.gd32assistant.tools.EnvironmentReport
import io.github.gd32assistant.tools.EnvironmentReportRenderer
import io.github.gd32assistant.tools.ToolDetector
import io.github.gd32assistant.tools.ToolchainSettings
import io.github.gd32assistant.tools.ToolchainSnapshot
import io.github.gd32assistant.state.Gd32ProjectService
import java.awt.BorderLayout
import java.awt.Font
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities

/** Settings → Tools → GD32 Assistant. Paths are only persisted when the user presses Apply. */
class Gd32SettingsConfigurable : Configurable {

    private var panel: ToolchainSettingsPanel? = null

    override fun getDisplayName(): String = "GD32 Assistant"

    override fun createComponent(): JComponent {
        val created = ToolchainSettingsPanel()
        panel = created
        return created.component()
    }

    override fun isModified(): Boolean = panel?.isModified() ?: false

    @Throws(ConfigurationException::class)
    override fun apply() {
        val current = panel ?: return
        val issues = current.validate()
        if (issues.isNotEmpty()) {
            throw ConfigurationException(issues.joinToString("\n") { it.toString() }, "工具设置无效")
        }
        ToolchainSettings.getInstance().update(current.snapshot())
        // Apply takes effect in already-open project task trees, without requiring a restart.
        ProjectManager.getInstance().openProjects.filterNot { it.isDisposed }.forEach {
            Gd32ProjectService.getInstance(it).refresh()
        }
    }

    override fun reset() {
        panel?.reset()
    }

    override fun disposeUIResources() {
        panel?.dispose()
        panel = null
    }
}

/**
 * Tool path editing plus the on-demand environment check. All checks run on a pooled thread; the
 * UI thread only renders results.
 */
class ToolchainSettingsPanel : Disposable {

    private val cmake = PathInputField(false, "/path/to/cmake")
    private val ctest = PathInputField(false, "可留空，默认使用与 CMake 同目录的 ctest")
    private val ninja = PathInputField(false, "/path/to/ninja")
    private val python = PathInputField(false, "/path/to/python3")
    private val gccRoot = PathInputField(true, "Arm GNU Toolchain 根目录（包含 bin/arm-none-eabi-gcc）")
    private val gdb = PathInputField(false, "可留空，默认使用 GCC 根目录下的 arm-none-eabi-gdb")
    private val openocd = PathInputField(false, "/usr/bin/openocd")
    private val openocdScripts = PathInputField(true, "/usr/share/openocd/scripts")

    private val resultArea = JBTextArea().apply {
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scaleFontSize(12f))
        text = "点击“检查环境”运行只读检查。检查不会连接开发板、不会修改系统，也不会安装软件。"
    }
    private val summaryLabel = JBLabel(" ")
    private val checking = AtomicBoolean(false)
    private val cancelCheck = AtomicBoolean(false)
    private val disposed = AtomicBoolean(false)
    private val checkButton = JButton("检查当前配置")
    private val cancelButton = JButton("取消检查").apply { isEnabled = false }
    private val detectButton = JButton("自动检测建议")
    private val root = JPanel(BorderLayout())

    init {
        detectButton.addActionListener { autoDetect() }
        checkButton.addActionListener { runCheck() }
        cancelButton.addActionListener {
            cancelCheck.set(true)
            summaryLabel.text = "正在取消检查…"
        }
        val buttons = JPanel().apply {
            add(detectButton)
            add(checkButton)
            add(cancelButton)
            add(summaryLabel)
        }
        val form = FormBuilder.createFormBuilder()
            .addLabeledComponent(JBLabel("CMake 可执行文件："), cmake)
            .addLabeledComponent(JBLabel("CTest 可执行文件："), ctest)
            .addLabeledComponent(JBLabel("Ninja 可执行文件："), ninja)
            .addLabeledComponent(JBLabel("Python 3 可执行文件："), python)
            .addLabeledComponent(JBLabel("Arm GCC 根目录："), gccRoot)
            .addLabeledComponent(JBLabel("Arm GDB 可执行文件："), gdb)
            .addLabeledComponent(JBLabel("OpenOCD 可执行文件："), openocd)
            .addLabeledComponent(JBLabel("OpenOCD scripts 目录："), openocdScripts)
        root.add(form.panel, BorderLayout.NORTH)
        val center = JPanel(BorderLayout())
        center.add(buttons, BorderLayout.NORTH)
        center.add(JBScrollPane(resultArea), BorderLayout.CENTER)
        root.add(center, BorderLayout.CENTER)
        reset()
        val saved = ToolchainSettings.getInstance().snapshot()
        if (saved == ToolchainSnapshot()) autoDetect()
    }

    fun component(): JComponent = root

    fun reset() {
        val snapshot = ToolchainSettings.getInstance().snapshot()
        cmake.text = snapshot.cmakeExecutable
        ctest.text = snapshot.ctestExecutable
        ninja.text = snapshot.ninjaExecutable
        python.text = snapshot.pythonExecutable
        gccRoot.text = snapshot.armGccRoot
        gdb.text = snapshot.armGdbExecutable
        openocd.text = snapshot.openocdExecutable
        openocdScripts.text = snapshot.openocdScripts
    }

    fun snapshot(): ToolchainSnapshot = ToolchainSnapshot(
        cmakeExecutable = cmake.text,
        ctestExecutable = ctest.text,
        ninjaExecutable = ninja.text,
        pythonExecutable = python.text,
        armGccRoot = gccRoot.text,
        armGdbExecutable = gdb.text,
        openocdExecutable = openocd.text,
        openocdScripts = openocdScripts.text,
    )

    fun isModified(): Boolean = snapshot() != ToolchainSettings.getInstance().snapshot()

    fun validate(): List<ValidationIssue> {
        val current = snapshot()
        return PathPolicy.validateToolPath("CMake", current.cmakeExecutable, mustExist = false) +
            PathPolicy.validateToolPath("CTest", current.ctestExecutable, mustExist = false) +
            PathPolicy.validateToolPath("Ninja", current.ninjaExecutable, mustExist = false) +
            PathPolicy.validateToolPath("Python 3", current.pythonExecutable, mustExist = false) +
            PathPolicy.validateToolPath("Arm GCC 根目录", current.armGccRoot, mustExist = false) +
            PathPolicy.validateToolPath("Arm GDB", current.armGdbExecutable, mustExist = false) +
            PathPolicy.validateToolPath("OpenOCD", current.openocdExecutable, mustExist = false) +
            PathPolicy.validateToolPath("OpenOCD scripts", current.openocdScripts, mustExist = false)
    }

    private fun autoDetect() {
        detectButton.isEnabled = false
        ApplicationManager.getApplication().executeOnPooledThread {
            val suggestion = runCatching { AutoDetect.suggest() }.getOrNull()
            SwingUtilities.invokeLater {
                if (disposed.get()) return@invokeLater
                detectButton.isEnabled = true
                if (suggestion == null) {
                    summaryLabel.text = "自动检测失败"
                    return@invokeLater
                }
                // Only fill empty fields: saved values always win over suggestions.
                var filled = 0
                fun fill(field: PathInputField, value: String) {
                    if (field.text.isEmpty() && value.isNotEmpty()) {
                        field.text = value
                        filled++
                    }
                }
                fill(cmake, suggestion.cmakeExecutable)
                fill(ctest, suggestion.ctestExecutable)
                fill(ninja, suggestion.ninjaExecutable)
                fill(python, suggestion.pythonExecutable)
                fill(gccRoot, suggestion.armGccRoot)
                fill(gdb, suggestion.armGdbExecutable)
                fill(openocd, suggestion.openocdExecutable)
                fill(openocdScripts, suggestion.openocdScripts)
                summaryLabel.text = "已填入 $filled 个空字段；检查后点击 Apply 保存"
            }
        }
    }

    private fun runCheck() {
        if (!checking.compareAndSet(false, true)) return
        cancelCheck.set(false)
        checkButton.isEnabled = false
        cancelButton.isEnabled = true
        summaryLabel.text = "检查中…"
        resultArea.text = "正在检查当前表单配置（不保存；点击 Apply 才生效）…\n"
        val tools = snapshot()
        ApplicationManager.getApplication().executeOnPooledThread {
            val report: EnvironmentReport = runCatching {
                ToolDetector(DefaultProcessRunner()).detect(tools) { cancelCheck.get() }
            }.getOrElse { error ->
                EnvironmentReport(
                    listOf(
                        io.github.gd32assistant.tools.ToolCheck(
                            "internal",
                            "内部错误",
                            "",
                            "",
                            io.github.gd32assistant.tools.CheckStatus.INCOMPATIBLE,
                            error.message ?: error.javaClass.simpleName,
                            "请查看 idea.log 并向插件维护者报告",
                        ),
                    ),
                )
            }
            SwingUtilities.invokeLater {
                if (disposed.get()) return@invokeLater
                checking.set(false)
                checkButton.isEnabled = true
                cancelButton.isEnabled = false
                resultArea.text = EnvironmentReportRenderer.render(report)
                summaryLabel.text = report.summary
            }
        }
    }

    override fun dispose() {
        disposed.set(true)
        cancelCheck.set(true)
    }
}
