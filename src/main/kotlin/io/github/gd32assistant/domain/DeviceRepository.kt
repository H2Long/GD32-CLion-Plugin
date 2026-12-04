package io.github.gd32assistant.domain

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Read-only chip database. Only devices with a complete, validated definition are returned;
 * unknown ids are rejected instead of silently falling back to another chip.
 */
class DeviceRepository(private val devices: Map<String, DeviceDefinition>) {

    fun all(): List<DeviceDefinition> = devices.values.sortedBy { it.displayName }

    fun get(id: String): DeviceDefinition? = devices[id]

    fun require(id: String): DeviceDefinition =
        devices[id] ?: throw ValidationException(listOf(ValidationIssue("deviceId", "不支持的芯片：$id")))

    companion object {
        const val RESOURCE_PATH = "/devices/gd32f303cct6.json"

        fun fromResources(): DeviceRepository {
            fun resource(path: String): String = DeviceRepository::class.java.getResourceAsStream(path)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: throw IllegalStateException("插件资源缺失：$path")
            val ids = JsonParser.parseString(resource("/devices/index.json")).asJsonArray.map { it.asString }
            require(ids.isNotEmpty() && ids.distinct().size == ids.size) { "设备索引为空或重复" }
            val definitions = ids.map { id ->
                require(id.matches(Regex("[a-z0-9]+"))) { "设备 id 不合法：$id" }
                parseDevice(resource("/devices/$id.json")).also { require(it.id == id) }
            }
            return DeviceRepository(definitions.associateBy { it.id })
        }

        /**
         * Parses and validates a device definition. Validation is strict about the facts the
         * firmware template depends on, and rejects unknown schema versions.
         */
        fun parseDevice(json: String): DeviceDefinition {
            val issues = mutableListOf<ValidationIssue>()
            val root: JsonObject = try {
                JsonParser.parseString(json).asJsonObject
            } catch (e: Exception) {
                throw ValidationException(listOf(ValidationIssue("", "设备数据不是合法 JSON：${e.message}")))
            }

            fun fail(field: String, message: String): Nothing {
                issues += ValidationIssue(field, message)
                throw ValidationException(issues.toList())
            }

            val schemaVersion = root.get("schemaVersion")?.takeIf { it.isJsonPrimitive }?.asInt
                ?: fail("schemaVersion", "缺少 schemaVersion")
            if (schemaVersion != 1) fail("schemaVersion", "未知 schemaVersion=$schemaVersion，仅支持 1")

            val id = root.string("id") ?: fail("id", "缺少 id")
            val displayName = root.string("displayName") ?: fail("displayName", "缺少 displayName")
            val family = root.string("family") ?: fail("family", "缺少 family")
            val packageName = root.string("package") ?: fail("package", "缺少 package")
            val core = root.string("core") ?: fail("core", "缺少 core")
            val fpu = root.string("fpu") ?: fail("fpu", "缺少 fpu")
            val floatAbi = root.string("floatAbi") ?: fail("floatAbi", "缺少 floatAbi")

            val cpuFlags = root.array("cpuFlags")?.mapNotNull { it.asStringOrNull() } ?: emptyList()
            if (cpuFlags.isEmpty()) fail("cpuFlags", "cpuFlags 不能为空")

            val flashOrigin = root.long("flashOrigin") ?: fail("flashOrigin", "缺少 flashOrigin")
            val flashBytes = root.long("flashBytes") ?: fail("flashBytes", "缺少 flashBytes")
            val ramOrigin = root.long("ramOrigin") ?: fail("ramOrigin", "缺少 ramOrigin")
            val ramBytes = root.long("ramBytes") ?: fail("ramBytes", "缺少 ramBytes")
            val stackBytes = root.long("stackBytes") ?: fail("stackBytes", "缺少 stackBytes")
            val vectorWords = root.int("vectorWords") ?: fail("vectorWords", "缺少 vectorWords")

            if (flashBytes <= 0 || flashBytes % 1024L != 0L || flashBytes > 4L * 1024 * 1024) {
                fail("flashBytes", "Flash 容量必须是 1 KiB 倍数且合理，实际 $flashBytes")
            }
            if (ramBytes <= 0 || ramBytes % 1024L != 0L || ramBytes > 2L * 1024 * 1024) {
                fail("ramBytes", "SRAM 容量必须是 1 KiB 倍数且合理，实际 $ramBytes")
            }
            if (flashOrigin % 1024L != 0L) fail("flashOrigin", "Flash 起点必须 1 KiB 对齐")
            if (ramOrigin % 8L != 0L) fail("ramOrigin", "SRAM 起点必须 8 字节对齐")
            if (stackBytes <= 0 || stackBytes % 8L != 0L) fail("stackBytes", "栈预算必须为正且 8 字节对齐")
            if (vectorWords !in 16..512) fail("vectorWords", "向量表长度不合理：$vectorWords")

            val vendorDefine = root.string("vendorDefine") ?: fail("vendorDefine", "缺少 vendorDefine")
            val templateId = root.string("templateId") ?: fail("templateId", "缺少 templateId")
            if (!templateId.matches(Regex("[a-z0-9][a-z0-9.-]*"))) fail("templateId", "templateId 格式不合法")

            val supportedClocks = root.array("supportedClocks")?.mapNotNull { it.asStringOrNull() }
                ?.map { ClockId.fromId(it) ?: fail("supportedClocks", "不支持的时钟项：$it") }
                ?: fail("supportedClocks", "缺少 supportedClocks")
            if (supportedClocks.isEmpty()) fail("supportedClocks", "supportedClocks 不能为空")

            val defaultClock = ClockId.fromId(root.string("defaultClock") ?: fail("defaultClock", "缺少 defaultClock"))
                ?: fail("defaultClock", "默认时钟不在支持列表中")
            if (defaultClock !in supportedClocks) fail("defaultClock", "默认时钟不在支持列表中")

            val supportedProbes = root.array("supportedProbes")?.mapNotNull { it.asStringOrNull() }
                ?.map { ProbeId.fromId(it) ?: fail("supportedProbes", "不支持的探针：$it") }
                ?: fail("supportedProbes", "缺少 supportedProbes")
            if (supportedProbes.isEmpty()) fail("supportedProbes", "supportedProbes 不能为空")

            val defaultProbe = ProbeId.fromId(root.string("defaultProbe") ?: fail("defaultProbe", "缺少 defaultProbe"))
                ?: fail("defaultProbe", "默认探针不在支持列表中")
            if (defaultProbe !in supportedProbes) fail("defaultProbe", "默认探针不在支持列表中")

            val ocd = root.obj("openocdMetadata") ?: fail("openocdMetadata", "缺少 openocdMetadata")
            val openocd = OpenOcdMetadata(
                targetScript = ocd.string("targetScript") ?: fail("openocdMetadata.targetScript", "缺少 targetScript"),
                swdDpId = ocd.string("swdDpId") ?: fail("openocdMetadata.swdDpId", "缺少 swdDpId"),
                flashSizeBytes = ocd.long("flashSizeBytes") ?: fail("openocdMetadata.flashSizeBytes", "缺少 flashSizeBytes"),
                workAreaBytes = ocd.long("workAreaBytes") ?: fail("openocdMetadata.workAreaBytes", "缺少 workAreaBytes"),
                adapterSpeedKHz = ocd.int("adapterSpeedKHz") ?: fail("openocdMetadata.adapterSpeedKHz", "缺少 adapterSpeedKHz"),
                hardwareVerified = ocd.get("hardwareVerified")?.asBoolean ?: false,
            )
            if (openocd.flashSizeBytes != flashBytes) {
                fail("openocdMetadata.flashSizeBytes", "OpenOCD Flash 容量与 flashBytes 不一致")
            }
            if (openocd.workAreaBytes <= 0 || openocd.adapterSpeedKHz <= 0) {
                fail("openocdMetadata", "OpenOCD 工作区或 SWD 速率必须为正")
            }
            if (!openocd.targetScript.matches(Regex("target/[A-Za-z0-9_.-]+\\.cfg"))) {
                fail("openocdMetadata.targetScript", "targetScript 必须形如 target/xxx.cfg")
            }

            val provenance = root.array("provenance")?.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                Provenance(
                    kind = obj.string("kind") ?: "",
                    url = obj.string("url") ?: "",
                    supports = obj.string("supports") ?: "",
                )
            } ?: emptyList()
            if (provenance.isEmpty() || provenance.any { it.kind.isEmpty() || it.url.isEmpty() || it.supports.isEmpty() }) {
                fail("provenance", "provenance 至少需要一条包含 kind/url/supports 的记录")
            }

            return DeviceDefinition(
                schemaVersion = schemaVersion,
                id = id,
                displayName = displayName,
                family = family,
                packageName = packageName,
                core = core,
                fpu = fpu,
                floatAbi = floatAbi,
                cpuFlags = cpuFlags,
                flashOrigin = flashOrigin,
                flashBytes = flashBytes,
                ramOrigin = ramOrigin,
                ramBytes = ramBytes,
                stackBytes = stackBytes,
                vectorWords = vectorWords,
                vendorDefine = vendorDefine,
                templateId = templateId,
                supportedClocks = supportedClocks,
                defaultClock = defaultClock,
                supportedProbes = supportedProbes,
                defaultProbe = defaultProbe,
                openocd = openocd,
                provenance = provenance,
            )
        }

        private fun JsonObject.string(field: String): String? =
            get(field)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

        private fun JsonObject.long(field: String): Long? =
            get(field)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong

        private fun JsonObject.int(field: String): Int? =
            get(field)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

        private fun JsonObject.obj(field: String): JsonObject? =
            get(field)?.takeIf { it.isJsonObject }?.asJsonObject

        private fun JsonObject.array(field: String): JsonArray? =
            get(field)?.takeIf { it.isJsonArray }?.asJsonArray

        private fun JsonElement.asStringOrNull(): String? =
            if (isJsonPrimitive && asJsonPrimitive.isString) asString else null
    }
}
