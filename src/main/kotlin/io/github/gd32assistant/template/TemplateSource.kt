package io.github.gd32assistant.template

import java.io.InputStream
import java.security.MessageDigest

/** One file shipped inside the plugin JAR. */
data class TemplateFile(val path: String, val size: Long, val sha256: String)

data class TemplateManifest(val templateId: String, val version: String, val files: List<TemplateFile>) {
    val totalBytes: Long get() = files.sumOf { it.size }
}

/**
 * Read-only template access. The production implementation reads from plugin resources, so a
 * generated project never depends on the machine that built the plugin.
 */
interface TemplateSource {
    fun manifest(): TemplateManifest

    /** Must only be called with a path declared in [manifest]. */
    fun read(path: String): ByteArray
}

class ResourceTemplateSource(private val templateId: String) : TemplateSource {

    private val manifest by lazy { loadManifest() }

    override fun manifest(): TemplateManifest = manifest

    override fun read(path: String): ByteArray {
        val declared = manifest.files.firstOrNull { it.path == path }
            ?: throw IllegalArgumentException("模板资源未声明：$path")
        val bytes = open(path).use { it.readBytes() }
        if (bytes.size.toLong() != declared.size) {
            throw IllegalStateException("模板资源大小不符：$path（期望 ${declared.size}，实际 ${bytes.size}）")
        }
        val digest = sha256(bytes)
        if (!digest.equals(declared.sha256, ignoreCase = true)) {
            throw IllegalStateException("模板资源哈希不符：$path")
        }
        return bytes
    }

    private fun open(relative: String): InputStream {
        val resource = "/templates/$templateId/$relative"
        return ResourceTemplateSource::class.java.getResourceAsStream(resource)
            ?: throw IllegalStateException("插件资源缺失：$resource")
    }

    private fun loadManifest(): TemplateManifest {
        val text = open("manifest.json").use { it.readBytes().toString(Charsets.UTF_8) }
        return TemplateManifestParser.parse(templateId, text)
    }

    companion object {
        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

object TemplateManifestParser {
    fun parse(expectedTemplateId: String, json: String): TemplateManifest {
        val root = com.google.gson.JsonParser.parseString(json).asJsonObject
        val templateId = root.get("templateId")?.asString ?: error("模板清单缺少 templateId")
        if (templateId != expectedTemplateId) error("模板清单 id 不符：$templateId")
        val version = root.get("version")?.asString ?: "1.0.0"
        val files = mutableListOf<TemplateFile>()
        for (element in root.getAsJsonArray("files") ?: error("模板清单缺少 files")) {
            val obj = element.asJsonObject
            files += TemplateFile(
                path = obj.get("path").asString,
                size = obj.get("size").asLong,
                sha256 = obj.get("sha256").asString,
            )
        }
        require(files.isNotEmpty()) { "模板清单为空" }
        require(files.map { it.path }.toSet().size == files.size) { "模板清单包含重复路径" }
        return TemplateManifest(templateId, version, files)
    }
}
