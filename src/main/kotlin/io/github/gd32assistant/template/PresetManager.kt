package io.github.gd32assistant.template

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Merges the plugin-managed presets into `CMakeUserPresets.json` without touching anything the
 * user (or another tool) owns. Presets carrying the vendor owner marker are the only entries this
 * plugin may replace; a same-name entry without the marker is a conflict, not something to steal.
 */
class PresetManager {

    sealed interface MergeResult {
        /** New serialized content that differs from the input. */
        data class Content(val text: String) : MergeResult

        /** Result equals the existing document; nothing needs to be written. */
        data class Unchanged(val text: String) : MergeResult

        /** A same-name preset exists without the owner marker. File must not be modified. */
        data class Conflict(val message: String) : MergeResult

        /** Unparsable or unsupported document. File must not be modified. */
        data class Invalid(val message: String) : MergeResult
    }

    sealed interface WriteResult {
        data class Written(val path: Path, val backup: Path?) : WriteResult
        data object Unchanged : WriteResult
        data class Rejected(val message: String) : WriteResult
    }

    fun merge(existingText: String?, config: ProjectConfig, tools: ToolchainSnapshot): MergeResult {
        val debugPreset = configurePreset("gd32-assistant-debug", "Debug", config, tools, release = false)
        val releasePreset = JsonObject().apply {
            addProperty("name", "gd32-assistant-release")
            addProperty("displayName", "GD32 Assistant Release")
            addProperty("inherits", "gd32-assistant-debug")
            addProperty("binaryDir", "\${sourceDir}/build/gd32-assistant/release")
            add("vendor", ownerMarker())
            add("cacheVariables", JsonObject().apply { addProperty("CMAKE_BUILD_TYPE", "Release") })
        }
        val buildDebug = buildPreset("gd32-assistant-debug")
        val buildRelease = buildPreset("gd32-assistant-release")
        val testDebug = testPreset("gd32-assistant-debug")
        val testRelease = testPreset("gd32-assistant-release")

        val desired = OrderedMap<PresetKind, List<JsonObject>>(
            PresetKind.CONFIGURE to listOf(debugPreset, releasePreset),
            PresetKind.BUILD to listOf(buildDebug, buildRelease),
            PresetKind.TEST to listOf(testDebug, testRelease),
        )

        if (existingText == null || existingText.isBlank()) {
            val root = JsonObject()
            root.addProperty("version", 6)
            root.add("cmakeMinimumRequired", JsonObject().apply {
                addProperty("major", 3)
                addProperty("minor", 25)
                addProperty("patch", 0)
            })
            root.add(PresetKind.CONFIGURE.field, JsonArray())
            root.add(PresetKind.BUILD.field, JsonArray())
            root.add(PresetKind.TEST.field, JsonArray())
            applyDesired(root, desired)
            return MergeResult.Content(gson.toJson(root) + "\n")
        }

        val root: JsonObject = try {
            JsonParser.parseString(existingText).asJsonObject
        } catch (e: Exception) {
            return MergeResult.Invalid("CMakeUserPresets.json 不是合法 JSON：${e.message}")
        }
        val version = root.get("version")?.takeIf { it.isJsonPrimitive }?.asInt ?: -1
        if (version != 6) {
            return MergeResult.Invalid(
                "CMakeUserPresets.json 使用 presets schema 版本 $version，本插件只自动合并版本 6（CMake ≥ 3.25）。" +
                    "请手工迁移或移走该文件后重试。",
            )
        }

        for (kind in PresetKind.entries) {
            val array = root.getAsJsonArray(kind.field)
            if (array == null) continue
            for (element in array) {
                val name = element.asJsonObject.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: continue
                if (desired[kind]!!.any { it.get("name").asString == name } && !isManaged(element)) {
                    return MergeResult.Conflict(
                        "CMakeUserPresets.json 中已存在同名 ${kind.field} 预设 '$name'，且不是 GD32 Assistant 创建的。" +
                            "为避免抢占用户配置，本次不写入。请重命名或删除该预设后重试。",
                    )
                }
            }
        }

        val original = root.deepCopy()
        applyDesired(root, desired)
        if (root == original) {
            return MergeResult.Unchanged(gson.toJson(root) + "\n")
        }
        return MergeResult.Content(gson.toJson(root) + "\n")
    }

    /**
     * Writes the merged presets atomically. A one-time `.bak` backup of the previous user file is
     * kept next to it. Returns [WriteResult.Rejected] for conflicts or unsupported documents,
     * leaving the existing file bytes untouched.
     */
    fun writeToProject(projectRoot: Path, config: ProjectConfig, tools: ToolchainSnapshot): WriteResult {
        val target = projectRoot.resolve(FILE_NAME)
        val existing = if (Files.isRegularFile(target)) {
            try {
                Files.readString(target, StandardCharsets.UTF_8)
            } catch (e: IOException) {
                return WriteResult.Rejected("无法读取 ${FILE_NAME}：${e.message}")
            }
        } else {
            null
        }
        return when (val merged = merge(existing, config, tools)) {
            is MergeResult.Conflict -> WriteResult.Rejected(merged.message)
            is MergeResult.Invalid -> WriteResult.Rejected(merged.message)
            is MergeResult.Unchanged -> WriteResult.Unchanged
            is MergeResult.Content -> {
                val backup = if (existing != null) backupOnce(target, existing) else null
                try {
                    atomicWrite(target, merged.text)
                } catch (e: IOException) {
                    return WriteResult.Rejected("写入 ${FILE_NAME} 失败：${e.message}")
                }
                WriteResult.Written(target, backup)
            }
            else -> WriteResult.Rejected("未知的预设合并结果")
        }
    }

    private fun backupOnce(target: Path, existing: String): Path? {
        val backup = target.resolveSibling("$FILE_NAME.bak")
        if (Files.exists(backup)) return backup
        return try {
            Files.writeString(backup, existing, StandardCharsets.UTF_8)
            backup
        } catch (e: IOException) {
            null
        }
    }

    private fun atomicWrite(target: Path, text: String) {
        val temp = Files.createTempFile(target.parent, "CMakeUserPresets", ".json.tmp")
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8)
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun configurePreset(
        name: String,
        displayName: String,
        config: ProjectConfig,
        tools: ToolchainSnapshot,
        release: Boolean,
    ): JsonObject {
        val cache = JsonObject()
        cache.addProperty("CMAKE_BUILD_TYPE", if (release) "Release" else "Debug")
        if (tools.armGccRoot.isNotEmpty()) cache.addProperty("ARM_GCC_ROOT", tools.armGccRoot)
        val compiler = tools.armGccCompiler
        if (compiler.isNotEmpty()) {
            cache.addProperty("CMAKE_C_COMPILER", compiler)
            cache.addProperty("CMAKE_ASM_COMPILER", compiler)
        }
        if (tools.ninjaExecutable.isNotEmpty()) cache.addProperty("CMAKE_MAKE_PROGRAM", tools.ninjaExecutable)
        if (tools.pythonExecutable.isNotEmpty()) cache.addProperty("Python3_EXECUTABLE", tools.pythonExecutable)
        // Only write OpenOCD paths that were actually configured; never a stale/empty path.
        if (tools.openocdExecutable.isNotEmpty()) cache.addProperty("OPENOCD_EXECUTABLE", tools.openocdExecutable)
        if (tools.openocdScripts.isNotEmpty()) cache.addProperty("OPENOCD_SCRIPTS", tools.openocdScripts)
        cache.addProperty("GD32_CLOCK", config.clockId.id)
        cache.addProperty("GD32_PROBE", config.probeId.id)
        return JsonObject().apply {
            addProperty("name", name)
            addProperty("displayName", displayName)
            addProperty("inherits", if (release) "gd32-assistant-debug" else "debug")
            addProperty("binaryDir", "\${sourceDir}/build/gd32-assistant/${if (release) "release" else "debug"}")
            add("vendor", ownerMarker())
            add("cacheVariables", cache)
        }
    }

    private fun buildPreset(name: String): JsonObject = JsonObject().apply {
        addProperty("name", name)
        addProperty("configurePreset", name)
        add("vendor", ownerMarker())
    }

    private fun testPreset(name: String): JsonObject = JsonObject().apply {
        addProperty("name", name)
        addProperty("configurePreset", name)
        add("output", JsonObject().apply { addProperty("outputOnFailure", true) })
        add("vendor", ownerMarker())
    }

    private fun ownerMarker(): JsonObject = JsonObject().apply {
        add(OWNER_ID, JsonObject().apply {
            addProperty("managed", true)
            addProperty("schemaVersion", 1)
        })
    }

    private fun isManaged(element: JsonElement): Boolean {
        val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return false
        val vendor = obj.get("vendor")?.takeIf { it.isJsonObject }?.asJsonObject ?: return false
        val owner = vendor.get(OWNER_ID)?.takeIf { it.isJsonObject }?.asJsonObject ?: return false
        return owner.get("managed")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
    }

    /** Removes managed entries of [kind], prepends [desired] and leaves every other entry in place. */
    private fun applyDesired(root: JsonObject, desired: Map<PresetKind, List<JsonObject>>) {
        for (kind in PresetKind.entries) {
            val existing = root.getAsJsonArray(kind.field) ?: JsonArray()
            val kept = JsonArray()
            for (element in existing) {
                if (!isManaged(element)) kept.add(element)
            }
            val merged = JsonArray()
            desired[kind]?.forEach { merged.add(it) }
            kept.forEach { merged.add(it) }
            root.add(kind.field, merged)
        }
    }

    enum class PresetKind(val field: String) {
        CONFIGURE("configurePresets"),
        BUILD("buildPresets"),
        TEST("testPresets"),
    }

    /** Small insertion-ordered wrapper to keep the JSON field order readable. */
    private class OrderedMap<K, V>(private val pairs: List<Pair<K, V>>) : Map<K, V> by pairs.toMap() {
        constructor(vararg pairs: Pair<K, V>) : this(pairs.toList())
    }

    companion object {
        const val FILE_NAME = "CMakeUserPresets.json"
        const val OWNER_ID = "io.github.gd32assistant/1.0"
        const val OWNER_ID_V1 = "io.github.gd32assistant/1.0"
        private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
    }
}
