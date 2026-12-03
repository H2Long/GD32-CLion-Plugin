package io.github.gd32assistant.configuration

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.domain.ProjectConfigStore
import io.github.gd32assistant.template.PresetManager
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Two-file configuration commit. `project.json` and `CMakeUserPresets.json` cannot be renamed
 * atomically together on POSIX, so the transaction:
 * 1. re-reads both files and rejects external changes since the draft was loaded;
 * 2. computes both new contents and preflights preset conflicts before writing anything;
 * 3. writes a journal, backs up both originals, writes temp files and renames each;
 * 4. on any failure restores both originals (or removes a file that did not exist before);
 * 5. [recoverIfNeeded] rolls back an interrupted transaction at the next project open.
 */
class ProjectConfigurationTransaction(
    private val configStore: ProjectConfigStore = ProjectConfigStore(),
    private val presetManager: PresetManager = PresetManager(),
) {

    sealed interface Result {
        data class Success(val warnings: List<String>) : Result
        data class Conflict(val message: String) : Result
        data class Failed(val message: String) : Result
    }

    data class FileStamp(val exists: Boolean, val sha256: String)

    fun stamp(projectRoot: Path): Pair<FileStamp, FileStamp> = fileStamp(projectRoot.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH)) to
        fileStamp(projectRoot.resolve(PresetManager.FILE_NAME))

    private fun fileStamp(path: Path): FileStamp =
        if (!Files.isRegularFile(path)) {
            FileStamp(false, "")
        } else {
            FileStamp(true, sha256(path))
        }

    fun apply(
        projectRoot: Path,
        newConfig: ProjectConfig,
        tools: ToolchainSnapshot,
        expectedConfig: FileStamp,
        expectedPresets: FileStamp,
    ): Result {
        val configPath = projectRoot.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH)
        val presetsPath = projectRoot.resolve(PresetManager.FILE_NAME)
        val currentConfig = fileStamp(configPath)
        val currentPresets = fileStamp(presetsPath)
        if (currentConfig != expectedConfig || currentPresets != expectedPresets) {
            return Result.Conflict(
                "工程配置或 CMakeUserPresets.json 已被外部修改。草稿已保留；" +
                    "请点“重置”重新读取，确认后再应用。",
            )
        }

        val issues = io.github.gd32assistant.wizard.CreateGd32ProjectUseCase.validate(newConfig)
        if (issues.isNotEmpty()) return Result.Failed(issues.joinToString("\n"))

        val configJson = configStore.buildJson(newConfig)
        val existingPresets = if (currentPresets.exists) {
            runCatching { Files.readString(presetsPath, StandardCharsets.UTF_8) }.getOrElse {
                return Result.Failed("无法读取 ${PresetManager.FILE_NAME}：${it.message}")
            }
        } else {
            null
        }
        val merged = presetManager.merge(existingPresets, newConfig, tools)
        val presetsText = when (merged) {
            is PresetManager.MergeResult.Conflict -> return Result.Conflict(merged.message)
            is PresetManager.MergeResult.Invalid -> return Result.Failed(merged.message)
            is PresetManager.MergeResult.Content -> merged.text
            is PresetManager.MergeResult.Unchanged -> existingPresets
            else -> return Result.Failed("未知的预设合并结果")
        }

        val txnDir = projectRoot.resolve(".gd32/txn")
        val journal = txnDir.resolve("journal.json")
        try {
            Files.createDirectories(txnDir)
            val configBackup = txnDir.resolve("project.json.bak")
            val presetsBackup = txnDir.resolve("presets.json.bak")
            if (currentConfig.exists) Files.copy(configPath, configBackup, StandardCopyOption.REPLACE_EXISTING)
            if (currentPresets.exists) Files.copy(presetsPath, presetsBackup, StandardCopyOption.REPLACE_EXISTING)
            writeJournal(
                journal,
                Journal(
                    projectRoot = projectRoot.toString(),
                    configExisted = currentConfig.exists,
                    presetsExisted = currentPresets.exists,
                ),
            )

            val configTemp = Files.createTempFile(configPath.parent, "project", ".json.txn")
            val presetsTemp = Files.createTempFile(projectRoot, "CMakeUserPresets", ".json.txn")
            try {
                Files.writeString(configTemp, configJson, StandardCharsets.UTF_8)
                Files.move(configTemp, configPath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                if (presetsText != null) {
                    Files.writeString(presetsTemp, presetsText, StandardCharsets.UTF_8)
                    Files.move(presetsTemp, presetsPath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (e: IOException) {
                rollback(projectRoot, currentConfig.exists, currentPresets.exists)
                return Result.Failed(
                    "写入配置失败，已回滚到应用前的 project.json 与 CMakeUserPresets.json：${e.message}",
                )
            } finally {
                Files.deleteIfExists(configTemp)
                Files.deleteIfExists(presetsTemp)
            }

            Files.deleteIfExists(journal)
            Files.deleteIfExists(configBackup)
            Files.deleteIfExists(presetsBackup)
            return Result.Success(emptyList())
        } catch (e: IOException) {
            runCatching { rollback(projectRoot, currentConfig.exists, currentPresets.exists) }
            return Result.Failed("配置事务失败：${e.message}")
        }
    }

    /** Called on project open/refresh before any config read; repairs an interrupted transaction. */
    fun recoverIfNeeded(projectRoot: Path): String? {
        val journal = projectRoot.resolve(".gd32/txn/journal.json")
        if (!Files.isRegularFile(journal)) return null
        val parsed = runCatching {
            val root = JsonParser.parseString(Files.readString(journal, StandardCharsets.UTF_8)).asJsonObject
            Journal(
                projectRoot = root.get("projectRoot")?.asString ?: projectRoot.toString(),
                configExisted = root.get("configExisted")?.asBoolean ?: true,
                presetsExisted = root.get("presetsExisted")?.asBoolean ?: true,
            )
        }.getOrElse {
            return "检测到未完成的配置事务，但无法读取 journal：${it.message}"
        }
        rollback(projectRoot, parsed.configExisted, parsed.presetsExisted)
        runCatching { Files.deleteIfExists(journal) }
        return "检测到未完成的配置事务，已恢复应用前的 project.json 与 CMakeUserPresets.json。"
    }

    private fun rollback(projectRoot: Path, configExisted: Boolean, presetsExisted: Boolean) {
        val configPath = projectRoot.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH)
        val presetsPath = projectRoot.resolve(PresetManager.FILE_NAME)
        val configBackup = projectRoot.resolve(".gd32/txn/project.json.bak")
        val presetsBackup = projectRoot.resolve(".gd32/txn/presets.json.bak")
        restore(configPath, configBackup, configExisted)
        restore(presetsPath, presetsBackup, presetsExisted)
    }

    private fun restore(target: Path, backup: Path, existedBefore: Boolean) {
        if (existedBefore && Files.isRegularFile(backup)) {
            runCatching {
                Files.createDirectories(target.parent)
                Files.copy(backup, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } else if (!existedBefore) {
            runCatching { Files.deleteIfExists(target) }
        }
    }

    private fun writeJournal(path: Path, journal: Journal) {
        val root = JsonObject().apply {
            addProperty("projectRoot", journal.projectRoot)
            addProperty("configExisted", journal.configExisted)
            addProperty("presetsExisted", journal.presetsExisted)
        }
        Files.writeString(path, GSON.toJson(root) + "\n", StandardCharsets.UTF_8)
    }

    private data class Journal(
        val projectRoot: String,
        val configExisted: Boolean,
        val presetsExisted: Boolean,
    )

    private fun sha256(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val GSON = GsonBuilder().create()
    }
}
