package io.github.gd32assistant.wizard

import com.intellij.facet.ui.ValidationResult
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.ProjectGeneratorPeer
import com.jetbrains.cidr.cpp.cmake.projectWizard.generators.CLionProjectGenerator
import com.jetbrains.cidr.cpp.cmake.workspace.CMakeWorkspace
import io.github.gd32assistant.domain.PathPolicy
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.ide.Gd32Icons
import io.github.gd32assistant.tools.ToolchainSettings
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import javax.swing.Icon
import javax.swing.JComponent

/**
 * Native CLion project type. Registered under `com.intellij.directoryProjectGenerator`, so it
 * appears in Welcome screen → New Project and File → New → Project next to STM32CubeMX and
 * PlatformIO (see docs/v2/native-wizard-api.md for the SDK evidence).
 *
 * CLion creates and opens the project directory before calling [generateProject]; generation is
 * therefore additive and refuses to touch anything that already exists.
 */
class Gd32ProjectGenerator : CLionProjectGenerator<ProjectConfig>() {

    private val useCase = CreateGd32ProjectUseCase()
    private val peer by lazy { Gd32WizardPeer() }

    override fun getName(): String = "GD32"

    override fun getDescription(): String =
        "使用内置 GD32F303 系列模板创建 CMake 交叉编译工程（Arm GNU Toolchain + Ninja）。"

    override fun getLogo(): Icon = Gd32Icons.ProjectType

    override fun getGroupName(): String = EMBEDDED_PROJECTS_GROUP_NAME

    override fun getGroupDisplayName(): String = "Embedded Development"

    override fun getGroupOrder(): Int = GroupOrders.EMBEDDED.order

    override fun createPeer(): ProjectGeneratorPeer<ProjectConfig> = peer

    override fun getSettingsPanel(): JComponent = peer.component()

    override fun validate(baseDirPath: String): ValidationResult {
        peer.updateLocation(baseDirPath)
        peer.validate()?.let { return ValidationResult(it.message) }
        val path = try {
            Path.of(baseDirPath).toAbsolutePath().normalize()
        } catch (e: Exception) {
            return ValidationResult("路径无效：${e.message}")
        }
        val name = path.fileName?.toString() ?: return ValidationResult("请选择工程目录")
        val issues = PathPolicy.validateProjectName(name) + PathPolicy.validateHostPreparedTargetDirectory(path)
        if (issues.isNotEmpty()) return ValidationResult(issues.joinToString("\n") { it.toString() })
        val configIssues = CreateGd32ProjectUseCase.validate(peer.getSettings())
        if (configIssues.isNotEmpty()) return ValidationResult(configIssues.joinToString("\n"))
        return ValidationResult.OK
    }

    override fun generateProject(project: Project, baseDir: VirtualFile, settings: ProjectConfig, module: Module) {
        super.generateProject(project, baseDir, settings, module)
        val issues = CreateGd32ProjectUseCase.validate(settings)
        if (issues.isNotEmpty()) {
            Messages.showErrorDialog(project, issues.joinToString("\n"), "无法创建 GD32 工程")
            return
        }
        val target = Path.of(baseDir.path)
        try {
            val result = useCase.create(
                projectRoot = target,
                config = settings,
                tools = ToolchainSettings.getInstance().snapshot(),
                hostPreparedTarget = true,
            )
            RecentDeviceSettings.getInstance().remember(settings.deviceId)
            VfsUtil.markDirtyAndRefresh(true, true, true, baseDir)
            LocalFileSystemHolder.refresh(target)
            linkCmakeProject(project, target)
            if (result.warnings.isNotEmpty()) {
                LOG.info("GD32 project created with warnings: ${result.warnings.joinToString("; ")}")
            }
            LOG.info("GD32 project generated at ${result.projectRoot} (${result.fileCount} files)")
        } catch (e: Throwable) {
            LOG.warn("GD32 project generation failed for $target", e)
            Messages.showErrorDialog(
                project,
                "工程文件未能完整生成：${e.message}\n\n请检查目录权限后重试；已写入的部分文件已回滚，IDE 元数据未被修改。",
                "无法创建 GD32 工程",
            )
        }
    }

    /**
     * The wizard hands us a project that was opened before any CMakeLists.txt existed, so CLion has
     * not linked a CMake workspace yet. Link it once the CMake subsystem is initialized. This is the
     * same public [CMakeWorkspace] entry point the bundled generators use; failures are logged and
     * leave the user with the manual "Tools → CMake → Reload CMake Project" path.
     */
    private fun linkCmakeProject(project: Project, root: Path) {
        ApplicationManager.getApplication().executeOnPooledThread {
            if (project.isDisposed) return@executeOnPooledThread
            try {
                // The suspend overload is the non-deprecated, non-internal CMake workspace entry
                // point. The async overload is marked @ApiStatus.Internal by the verifier.
                runBlocking {
                    CMakeWorkspace.getInstance(project).linkCMakeProject(root.toFile())
                }
                LOG.info("Requested CMake link for $root")
            } catch (t: Throwable) {
                LOG.warn("Could not link CMake workspace for $root", t)
            }
        }
    }

    private companion object {
        val LOG: Logger = Logger.getInstance(Gd32ProjectGenerator::class.java)
        const val EMBEDDED_PROJECTS_GROUP_NAME = "Embedded"
    }

    private object LocalFileSystemHolder {
        fun refresh(path: Path) {
            val file = path.toFile()
            ApplicationManager.getApplication().runWriteAction {
                runCatching {
                    com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file)
                }
            }
        }
    }
}
