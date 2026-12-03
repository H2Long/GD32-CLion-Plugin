package io.github.gd32assistant.domain

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * Single source of truth for which paths are accepted. Spaces, CJK characters and ordinary
 * punctuation are supported; characters that neither CMake lists, CMake presets JSON nor the
 * template's Tcl `program {ELF}` invocation can carry safely are rejected early, for every
 * entry point (wizard, adopt-project, tool settings, preset import).
 */
object PathPolicy {

    /** Characters that break CMake list arguments or the Tcl braced `program {ELF}` call. */
    val FORBIDDEN_CHARS: Set<Char> = setOf('{', '}', ';', '\n', '\r', '\u0000')

    private val FORBIDDEN_DESCRIPTION = "花括号 { }、分号 ; 和换行符"

    fun forbiddenChars(text: String): List<Char> = text.filter { it in FORBIDDEN_CHARS }.toList().distinct()

    /** Validates a user-supplied project (directory) name. */
    fun validateProjectName(name: String): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            return listOf(ValidationIssue("工程名", "工程名不能为空"))
        }
        if (trimmed != name) {
            issues += ValidationIssue("工程名", "工程名首尾不能有空白字符")
        }
        if (trimmed == "." || trimmed == "..") {
            issues += ValidationIssue("工程名", "工程名不能是 . 或 ..")
        }
        if (trimmed.contains('/') || trimmed.contains('\\')) {
            issues += ValidationIssue("工程名", "工程名不能包含路径分隔符")
        }
        if (trimmed.length > 120) {
            issues += ValidationIssue("工程名", "工程名过长（最多 120 个字符）")
        }
        val forbidden = forbiddenChars(trimmed)
        if (forbidden.isNotEmpty()) {
            issues += ValidationIssue("工程名", "工程名包含不支持的字符：$FORBIDDEN_DESCRIPTION")
        }
        return issues
    }

    /** Validates a tool executable / directory path stored in the global settings. */
    fun validateToolPath(label: String, text: String, mustExist: Boolean = true): List<ValidationIssue> {
        if (text.isBlank()) return emptyList() // optional until used
        val issues = mutableListOf<ValidationIssue>()
        val path = Path.of(text)
        if (!path.isAbsolute) {
            issues += ValidationIssue(label, "必须使用绝对路径：$text")
        }
        val forbidden = forbiddenChars(text)
        if (forbidden.isNotEmpty()) {
            issues += ValidationIssue(label, "路径包含不支持的字符：$FORBIDDEN_DESCRIPTION")
        }
        if (mustExist && !Files.exists(path)) {
            issues += ValidationIssue(label, "路径不存在：$text")
        }
        return issues
    }

    /**
     * Validates the wizard target directory. The target must be absolute, the parent must exist
     * and be writable, and the target itself must either not exist or be an empty directory that
     * contains no symbolic links.
     */
    fun validateTargetDirectory(target: Path): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        if (!target.isAbsolute) {
            return listOf(ValidationIssue("目标目录", "目标目录必须是绝对路径：$target"))
        }
        val forbidden = forbiddenChars(target.toString())
        if (forbidden.isNotEmpty()) {
            issues += ValidationIssue("目标目录", "路径包含不支持的字符：$FORBIDDEN_DESCRIPTION")
        }
        val parent = target.parent
        if (parent == null) {
            issues += ValidationIssue("目标目录", "目标目录不能是文件系统根目录")
            return issues
        }
        if (!Files.isDirectory(parent)) {
            issues += ValidationIssue("目标目录", "父目录不存在：$parent")
            return issues
        }
        if (!Files.isWritable(parent)) {
            issues += ValidationIssue("目标目录", "父目录不可写：$parent")
        }
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(target)) {
                issues += ValidationIssue("目标目录", "目标目录不能是符号链接：$target")
            } else if (!Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
                issues += ValidationIssue("目标目录", "目标已存在且不是目录：$target")
            } else if (!isEmptyDirectory(target)) {
                issues += ValidationIssue("目标目录", "目标目录非空，请选择新目录：$target")
            }
        }
        return issues
    }

    fun isEmptyDirectory(path: Path): Boolean {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) return false
        return try {
            Files.newDirectoryStream(path).use { !it.iterator().hasNext() }
        } catch (e: IOException) {
            false
        }
    }

    /**
     * Entries the IDE itself may have created in the project directory before the native
     * "New Project" wizard hands the directory to a generator. They are host-owned: the plugin
     * must never touch them, and they do not make the directory "non-empty" for the wizard.
     */
    val HOST_OWNED_ENTRIES: Set<String> = setOf(".idea")

    /**
     * Validates a target directory for the native wizard. Unlike [validateTargetDirectory], the
     * directory may already exist when the IDE created it, as long as it is empty or contains only
     * host-owned metadata. The plugin still refuses to overwrite any user file.
     */
    fun validateHostPreparedTargetDirectory(target: Path): List<ValidationIssue> {
        val issues = validateParentForTarget(target).toMutableList()
        if (issues.isNotEmpty()) return issues
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return issues
        if (Files.isSymbolicLink(target)) {
            issues += ValidationIssue("目标目录", "目标目录不能是符号链接：$target")
            return issues
        }
        if (!Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            issues += ValidationIssue("目标目录", "目标已存在且不是目录：$target")
            return issues
        }
        val foreign = existingForeignEntries(target)
        if (foreign.isNotEmpty()) {
            issues += ValidationIssue(
                "目标目录",
                "目标目录已包含文件，原生向导只能写入空目录或仅含 IDE 元数据的目录。" +
                    "请选择新目录，或先移走：${foreign.take(5).joinToString(", ")}",
            )
        }
        return issues
    }

    /** Top-level entries that are neither host-owned nor safely replaceable by the plugin. */
    fun existingForeignEntries(target: Path): List<String> {
        if (!Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) return emptyList()
        val entries = try {
            Files.newDirectoryStream(target).use { stream ->
                stream.map { it.fileName.toString() }.toList()
            }
        } catch (e: IOException) {
            return listOf("<无法读取目录>")
        }
        return entries.filterNot { it in HOST_OWNED_ENTRIES }.sorted()
    }

    /** Shared parent/root checks so every entry point rejects the same dangerous locations. */
    fun validateParentForTarget(target: Path): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        if (!target.isAbsolute) {
            return listOf(ValidationIssue("目标目录", "目标目录必须是绝对路径：$target"))
        }
        val forbidden = forbiddenChars(target.toString())
        if (forbidden.isNotEmpty()) {
            issues += ValidationIssue("目标目录", "路径包含不支持的字符：$FORBIDDEN_DESCRIPTION")
        }
        val parent = target.parent
        if (parent == null) {
            issues += ValidationIssue("目标目录", "目标目录不能是文件系统根目录")
            return issues
        }
        if (target.fileName == null || target.toAbsolutePath().normalize() == target.root) {
            issues += ValidationIssue("目标目录", "目标目录不能是文件系统根目录")
            return issues
        }
        if (!Files.isDirectory(parent)) {
            issues += ValidationIssue("目标目录", "父目录不存在：$parent")
            return issues
        }
        if (!Files.isWritable(parent)) {
            issues += ValidationIssue("目标目录", "父目录不可写：$parent")
        }
        return issues
    }

    /** Validates a template-relative resource path (no absolute paths, no traversal, no symlinks). */
    fun validateTemplateRelativePath(relative: String): String? {
        if (relative.isEmpty()) return "模板路径为空"
        if (relative.startsWith("/") || relative.startsWith("\\")) return "模板路径不允许绝对路径：$relative"
        if (relative.contains(':')) return "模板路径不允许盘符：$relative"
        val normalized = relative.replace('\\', '/')
        val segments = normalized.split('/')
        if (segments.any { it.isEmpty() }) return "模板路径包含空段：$relative"
        if (segments.any { it == "." || it == ".." }) return "模板路径不允许 . 或 ..：$relative"
        if (normalized.isBlank()) return "模板路径为空"
        return null
    }
}
