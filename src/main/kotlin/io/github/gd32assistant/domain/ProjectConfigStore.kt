package io.github.gd32assistant.domain

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Reads and writes the portable `.gd32/project.json` project marker. */
class ProjectConfigStore {

    sealed interface LoadResult {
        data class Success(val config: ProjectConfig) : LoadResult
        data object Missing : LoadResult
        data class Invalid(val reason: String) : LoadResult
    }

    fun configPath(projectRoot: Path): Path = projectRoot.resolve(MARKER_RELATIVE_PATH)

    fun load(projectRoot: Path): LoadResult {
        val path = configPath(projectRoot)
        if (!Files.isRegularFile(path)) return LoadResult.Missing
        val text = try {
            Files.readString(path, StandardCharsets.UTF_8)
        } catch (e: IOException) {
            return LoadResult.Invalid("无法读取 $MARKER_RELATIVE_PATH：${e.message}")
        }
        return parse(text)
    }

    fun parse(text: String): LoadResult {
        val root: JsonObject = try {
            JsonParser.parseString(text).asJsonObject
        } catch (e: Exception) {
            return LoadResult.Invalid("$MARKER_RELATIVE_PATH 不是合法 JSON：${e.message}")
        }
        val schemaVersion = root.get("schemaVersion")?.takeIf { it.isJsonPrimitive }?.asInt ?: -1
        if (schemaVersion != ProjectConfig.CURRENT_SCHEMA_VERSION) {
            return LoadResult.Invalid(
                "$MARKER_RELATIVE_PATH 的 schemaVersion=$schemaVersion，本插件支持 ${ProjectConfig.CURRENT_SCHEMA_VERSION}",
            )
        }
        val deviceId = root.string("deviceId") ?: return LoadResult.Invalid("$MARKER_RELATIVE_PATH 缺少 deviceId")
        val templateId = root.string("templateId") ?: return LoadResult.Invalid("$MARKER_RELATIVE_PATH 缺少 templateId")
        val templateVersion = root.string("templateVersion") ?: ProjectConfig.TEMPLATE_VERSION
        val clockId = ClockId.fromId(root.string("clockId") ?: "")
            ?: return LoadResult.Invalid("$MARKER_RELATIVE_PATH 的 clockId 无效")
        val probeId = ProbeId.fromId(root.string("probeId") ?: "")
            ?: return LoadResult.Invalid("$MARKER_RELATIVE_PATH 的 probeId 无效")
        return LoadResult.Success(
            ProjectConfig(
                schemaVersion = schemaVersion,
                templateId = templateId,
                templateVersion = templateVersion,
                deviceId = deviceId,
                clockId = clockId,
                probeId = probeId,
            ),
        )
    }

    /** Atomic save: the previous file is kept if the rename fails. */
    fun save(projectRoot: Path, config: ProjectConfig) {
        val target = configPath(projectRoot)
        Files.createDirectories(target.parent)
        val json = buildJson(config)
        val temp = Files.createTempFile(target.parent, "project", ".json.tmp")
        try {
            Files.writeString(temp, json, StandardCharsets.UTF_8)
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun buildJson(config: ProjectConfig): String {
        val json = JsonObject()
        json.addProperty("schemaVersion", config.schemaVersion)
        json.addProperty("templateId", config.templateId)
        json.addProperty("templateVersion", config.templateVersion)
        json.addProperty("deviceId", config.deviceId)
        json.addProperty("clockId", config.clockId.id)
        json.addProperty("probeId", config.probeId.id)
        return GSON.toJson(json) + "\n"
    }

    private fun JsonObject.string(field: String): String? =
        get(field)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    companion object {
        const val MARKER_RELATIVE_PATH = ".gd32/project.json"
        private val GSON = GsonBuilder().setPrettyPrinting().create()
    }
}
