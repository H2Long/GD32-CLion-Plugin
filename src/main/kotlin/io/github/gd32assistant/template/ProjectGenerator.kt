package io.github.gd32assistant.template

import io.github.gd32assistant.domain.PathPolicy
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.domain.ProjectConfigStore
import io.github.gd32assistant.domain.ValidationException
import io.github.gd32assistant.domain.ValidationIssue
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Comparator

/**
 * Creates a complete project from the packaged template.
 *
 * Generation happens in a unique staging directory next to the target and is committed with a
 * single rename. Nothing outside the new project directory is written, and an existing non-empty
 * target is never touched.
 */
class ProjectGenerator(
    private val templateSource: TemplateSource,
    private val configStore: ProjectConfigStore = ProjectConfigStore(),
    private val presetManager: PresetManager = PresetManager(),
) {

    data class Request(
        val projectName: String,
        val parentDirectory: Path,
        val config: ProjectConfig,
        val tools: ToolchainSnapshot,
        /**
         * Set by the native CLion wizard: the IDE creates and opens the project directory before
         * the generator runs, and may have written `.idea`. In that mode generation is additive
         * and only ever adds paths that do not exist yet.
         */
        val hostPreparedTarget: Boolean = false,
    ) {
        val targetDirectory: Path get() = parentDirectory.resolve(projectName)
    }

    data class Result(
        val projectRoot: Path,
        val fileCount: Int,
        val presetsWritten: Boolean,
        val warnings: List<String>,
    )

    class GenerationException(message: String, cause: Throwable? = null) : Exception(message, cause)

    class CancelledException : Exception("工程创建已取消")

    fun generate(request: Request, isCancelled: () -> Boolean = { false }): Result {
        val name = request.projectName.trim()
        val parent = request.parentDirectory.toAbsolutePath().normalize()
        val target = parent.resolve(name)
        val issues = PathPolicy.validateProjectName(name) +
            if (request.hostPreparedTarget) {
                PathPolicy.validateHostPreparedTargetDirectory(target)
            } else {
                PathPolicy.validateTargetDirectory(target)
            }
        if (issues.isNotEmpty()) throw ValidationException(issues)

        val template = templateSource.manifest()
        if (template.templateId != request.config.templateId) {
            throw ValidationException(
                listOf(ValidationIssue("templateId", "模板 ${template.templateId} 与工程配置 ${request.config.templateId} 不一致")),
            )
        }
        for (file in template.files) {
            val problem = PathPolicy.validateTemplateRelativePath(file.path)
            if (problem != null) {
                throw GenerationException("模板清单包含不安全的路径：$problem")
            }
        }

        val staging = try {
            Files.createTempDirectory(parent, ".gd32-assistant-staging-")
        } catch (e: IOException) {
            throw GenerationException("无法在 ${parent} 创建临时目录：${e.message}", e)
        }

        try {
            var written = 0
            for (file in template.files) {
                if (isCancelled()) throw CancelledException()
                val destination = staging.resolve(outputPath(file.path)).normalize()
                if (!destination.startsWith(staging)) {
                    throw GenerationException("模板路径越界：${file.path}")
                }
                try {
                    Files.createDirectories(destination.parent)
                    Files.write(destination, templateSource.read(file.path))
                    written++
                } catch (e: IOException) {
                    throw GenerationException("写入模板文件失败 ${file.path}：${e.message}", e)
                }
            }
            if (isCancelled()) throw CancelledException()

            DeviceTemplateProjection.apply(staging, request.config)
            writeProjectMarker(staging, request.config)
            val presets = writePresets(staging, request)
            if (isCancelled()) throw CancelledException()

            verifyStaging(staging)
            commit(staging, target, request.hostPreparedTarget)
            return Result(target, written + 2, presets, buildWarnings(request))
        } catch (e: Throwable) {
            deleteRecursively(staging)
            throw e
        }
    }

    /** Some template resources are stored under a non-dot name (Gradle drops dotfiles). */
    private fun outputPath(templatePath: String): String = outputPathFor(templatePath)

    private fun writeProjectMarker(staging: Path, config: ProjectConfig) {
        try {
            configStore.save(staging, config)
        } catch (e: IOException) {
            throw GenerationException("写入 ${ProjectConfigStore.MARKER_RELATIVE_PATH} 失败：${e.message}", e)
        }
    }

    private fun writePresets(staging: Path, request: Request): Boolean {
        return when (val result = presetManager.writeToProject(staging, request.config, request.tools)) {
            is PresetManager.WriteResult.Written -> true
            PresetManager.WriteResult.Unchanged -> false
            is PresetManager.WriteResult.Rejected ->
                throw GenerationException("生成 CMakeUserPresets.json 被拒绝：${result.message}")
            else -> throw GenerationException("未知的预设写入结果")
        }
    }

    private fun verifyStaging(staging: Path) {
        // Every declared file plus the marker and presets must be present before the rename.
        val missing = mutableListOf<String>()
        for (file in templateSource.manifest().files) {
            if (!Files.isRegularFile(staging.resolve(outputPath(file.path)), LinkOption.NOFOLLOW_LINKS)) missing += outputPath(file.path)
        }
        for (extra in listOf(ProjectConfigStore.MARKER_RELATIVE_PATH, PresetManager.FILE_NAME)) {
            if (!Files.isRegularFile(staging.resolve(extra), LinkOption.NOFOLLOW_LINKS)) missing += extra
        }
        if (missing.isNotEmpty()) {
            throw GenerationException("生成的工程不完整，缺少：${missing.joinToString(", ")}")
        }
    }

    /** Re-checks the target immediately before the rename and preserves an existing empty dir. */
    private fun commit(staging: Path, target: Path, hostPreparedTarget: Boolean) {
        if (hostPreparedTarget && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            commitIntoExisting(staging, target)
            return
        }
        var removedEmptyTarget = false
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS) || !PathPolicy.isEmptyDirectory(target)) {
                throw GenerationException("目标目录在生成期间被占用，已取消：$target")
            }
            try {
                Files.delete(target)
                removedEmptyTarget = true
            } catch (e: IOException) {
                throw GenerationException("无法提交到目标目录 ${target}：${e.message}", e)
            }
        }
        try {
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            if (removedEmptyTarget) {
                runCatching { Files.createDirectories(target) }
            }
            throw GenerationException("无法把生成的工程移动到 ${target}：${e.message}", e)
        }
    }

    /**
     * Adds the staged files to a directory the IDE already created. All destination paths are
     * preflighted; any collision with an existing path aborts before a single file is moved.
     * On failure every top-level entry written by this session is removed again. Host-owned
     * metadata such as `.idea` is never touched.
     */
    private fun commitIntoExisting(staging: Path, target: Path) {
        if (!Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(target)) {
            throw GenerationException("目标目录不可写：$target")
        }
        val foreign = PathPolicy.existingForeignEntries(target)
        if (foreign.isNotEmpty()) {
            throw GenerationException(
                "IDE 准备的目标目录中出现了非插件文件，已取消：${foreign.take(5).joinToString(", ")}",
            )
        }
        val entries = try {
            Files.newDirectoryStream(staging).use { stream -> stream.map { it.fileName.toString() }.sorted() }
        } catch (e: IOException) {
            throw GenerationException("无法读取临时生成目录：${e.message}", e)
        }
        val collisions = entries.filter { Files.exists(target.resolve(it), LinkOption.NOFOLLOW_LINKS) }
        if (collisions.isNotEmpty()) {
            throw GenerationException(
                "目标目录已存在同名文件，已取消且未覆盖：${collisions.joinToString(", ")}",
            )
        }
        val created = mutableListOf<Path>()
        try {
            for (entry in entries) {
                val destination = target.resolve(entry)
                Files.move(staging.resolve(entry), destination, StandardCopyOption.ATOMIC_MOVE)
                created.add(destination)
            }
        } catch (e: IOException) {
            for (path in created.asReversed()) {
                runCatching { deleteRecursively(path) }
            }
            throw GenerationException("提交工程文件失败，已回滚本次写入：${e.message}", e)
        } finally {
            runCatching { deleteRecursively(staging) }
        }
    }

    private fun buildWarnings(request: Request): List<String> {
        val warnings = mutableListOf<String>()
        if (request.config.clockId.requiresExternalCrystal) {
            warnings += "已选择外部 HXTAL 8 MHz 时钟，请确认目标板上确有 8 MHz 晶振。"
        }
        val missing = buildList {
            if (!request.tools.hasCmake) add("CMake")
            if (!request.tools.hasNinja) add("Ninja")
            if (!request.tools.hasPython) add("Python 3")
            if (!request.tools.hasArmGcc) add("Arm GNU Toolchain")
            if (!request.tools.hasOpenOcd) add("OpenOCD")
        }
        if (missing.isNotEmpty()) {
            warnings += "以下工具尚未配置：${missing.joinToString("、")}。工程已生成，但相关操作暂不可用，" +
                "请在 Settings → Tools → GD32 Assistant 中设置后重新生成预设。"
        }
        return warnings
    }

    companion object {
        fun outputPathFor(templatePath: String): String =
            if (templatePath == "gitignore") ".gitignore" else templatePath

        fun deleteRecursively(path: Path) {
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
            Files.walk(path).use { stream ->
                stream.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.deleteIfExists(it) } }
            }
        }

        fun readTextUtf8(path: Path): String = Files.readString(path, StandardCharsets.UTF_8)
    }
}
