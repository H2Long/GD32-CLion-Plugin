package io.github.gd32assistant.execution

import io.github.gd32assistant.domain.Profile
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Deletes exactly one plugin-managed build directory after validating every boundary. The path is
 * always derived from [CommandPlanner], never from free-form user text. Symbolic links are never
 * followed, and the operation refuses roots, project roots, home directories and paths outside the
 * project. Existing V1 build trees without an owner marker are accepted only when CMakeCache proves
 * they belong to this project and the user explicitly confirmed the absolute path.
 */
class DeleteManagedBuildOperation(private val planner: CommandPlanner = CommandPlanner()) {

    data class Inspection(
        val buildDirectory: Path,
        val exists: Boolean,
        val ownerKnown: Boolean,
        val reason: String? = null,
    )

    fun inspect(projectRoot: Path, profile: Profile): Inspection {
        val root = canonical(projectRoot)
        val buildDir = planner.buildDirectory(root, profile).toAbsolutePath().normalize()
        boundaryProblem(root, buildDir)?.let { return Inspection(buildDir, true, false, it) }
        if (!Files.exists(buildDir, LinkOption.NOFOLLOW_LINKS)) {
            return Inspection(buildDir, false, false, "构建目录不存在：$buildDir")
        }
        val marker = readMarker(buildDir)
        val ownerKnown = marker == root.toString()
        if (ownerKnown) return Inspection(buildDir, true, true)
        val cacheOwner = readCacheOwner(buildDir)
        if (cacheOwner != null && cacheOwner == root.toString()) {
            return Inspection(buildDir, true, false)
        }
        return Inspection(
            buildDir,
            true,
            false,
            "构建目录没有插件所有权标记，且 CMakeCache 不能证明它属于本工程：$buildDir",
        )
    }

    /** Caller must have shown and accepted a confirmation naming the absolute path. */
    fun delete(projectRoot: Path, profile: Profile): DeleteOutcome {
        val info = inspect(projectRoot, profile)
        if (!info.exists) return DeleteOutcome.Skipped
        if (info.reason != null && info.reason.contains("不能证明")) {
            return DeleteOutcome.Failed(info.reason)
        }
        val buildDir = info.buildDirectory
        // Re-check immediately before deleting: paths can change while the confirmation is open.
        val root = canonical(projectRoot)
        boundaryProblem(root, buildDir)?.let { return DeleteOutcome.Failed(it) }
        return try {
            deleteTree(buildDir)
            if (Files.exists(buildDir, LinkOption.NOFOLLOW_LINKS)) {
                DeleteOutcome.Failed("删除后目录仍然存在：$buildDir")
            } else {
                DeleteOutcome.Deleted
            }
        } catch (e: IOException) {
            DeleteOutcome.Failed("删除构建目录失败（已保留日志）：${e.message}")
        }
    }

    /** Writes the owner marker after a successful configure; used by Full Clean validation. */
    fun markOwner(projectRoot: Path, profile: Profile) {
        val root = canonical(projectRoot)
        val buildDir = planner.buildDirectory(root, profile)
        if (!Files.isDirectory(buildDir)) return
        val marker = buildDir.resolve(MARKER_NAME)
        if (Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) return
        runCatching {
            Files.writeString(
                marker,
                "{\"projectRoot\":\"${jsonEscape(root.toString())}\",\"profile\":\"${profile.id}\",\"owner\":\"gd32-assistant\"}\n",
                StandardCharsets.UTF_8,
            )
        }
    }

    private fun boundaryProblem(root: Path, buildDir: Path): String? {
        if (buildDir == root) return "拒绝删除工程根目录"
        if (!buildDir.startsWith(root)) return "构建目录不在工程内，拒绝删除：$buildDir"
        val expected = root.resolve("build/gd32-assistant").resolve(buildDir.fileName)
        if (buildDir != expected) return "构建目录与受管路径不一致，拒绝删除：$buildDir"
        if (buildDir.fileName.toString() !in setOf("debug", "release")) {
            return "只允许删除受管的 Debug/Release 构建目录：$buildDir"
        }
        var current = root
        for (part in root.relativize(buildDir)) {
            current = current.resolve(part)
            if (Files.isSymbolicLink(current)) {
                return "构建目录路径包含符号链接，拒绝删除：$current"
            }
        }
        if (Files.exists(buildDir, LinkOption.NOFOLLOW_LINKS) &&
            Files.isSymbolicLink(buildDir)
        ) {
            return "构建目录是符号链接，拒绝删除：$buildDir"
        }
        return null
    }

    private fun readMarker(buildDir: Path): String? {
        val marker = buildDir.resolve(MARKER_NAME)
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) return null
        return runCatching {
            val text = Files.readString(marker, StandardCharsets.UTF_8)
            Regex("\"projectRoot\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"").find(text)?.groupValues?.get(1)
                ?.let { unescape(it) }
                ?.let { canonical(Path.of(it)) }
                ?.toString()
        }.getOrNull()
    }

    private fun readCacheOwner(buildDir: Path): String? {
        val cache = buildDir.resolve("CMakeCache.txt")
        if (!Files.isRegularFile(cache, LinkOption.NOFOLLOW_LINKS)) return null
        return runCatching {
            Files.readAllLines(cache, StandardCharsets.UTF_8).firstOrNull {
                it.startsWith("CMAKE_HOME_DIRECTORY:INTERNAL=")
            }?.substringAfter('=')?.let { canonical(Path.of(it)) }?.toString()
        }.getOrNull()
    }

    private fun deleteTree(path: Path) {
        Files.walkFileTree(path, emptySet(), Int.MAX_VALUE, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.deleteIfExists(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    private fun canonical(path: Path): Path = runCatching { path.toRealPath() }.getOrElse {
        path.toAbsolutePath().normalize()
    }

    private fun jsonEscape(text: String): String =
        text.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun unescape(text: String): String =
        text.replace("\\\"", "\"").replace("\\\\", "\\")

    companion object {
        const val MARKER_NAME = ".gd32-build-owner.json"
    }
}
