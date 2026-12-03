package io.github.gd32assistant

import com.google.gson.JsonParser
import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.ProbeId
import io.github.gd32assistant.template.PresetManager
import io.github.gd32assistant.tools.ToolchainSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PresetManagerTest {

    private val manager = PresetManager()

    private fun tools(openocd: Boolean = true) = Fixtures.tools().let {
        if (openocd) it else it.copy(openocdExecutable = "", openocdScripts = "")
    }

    @Test
    fun `new file contains managed presets with owner marker`() {
        val result = manager.merge(null, Fixtures.config(), tools())
        assertTrue(result is PresetManager.MergeResult.Content)
        val json = JsonParser.parseString((result as PresetManager.MergeResult.Content).text).asJsonObject
        assertEquals(6, json.get("version").asInt)
        assertEquals(25, json.getAsJsonObject("cmakeMinimumRequired").get("minor").asInt)

        val configure = json.getAsJsonArray("configurePresets")
        assertEquals(2, configure.size())
        val debug = configure[0].asJsonObject
        assertEquals("gd32-assistant-debug", debug.get("name").asString)
        assertEquals("\${sourceDir}/build/gd32-assistant/debug", debug.get("binaryDir").asString)
        assertTrue(debug.getAsJsonObject("vendor").has(PresetManager.OWNER_ID))
        val cache = debug.getAsJsonObject("cacheVariables")
        assertEquals("IRC8M", cache.get("GD32_CLOCK").asString)
        assertEquals("stlink", cache.get("GD32_PROBE").asString)
        assertEquals("/usr/bin/ninja", cache.get("CMAKE_MAKE_PROGRAM").asString)
        assertTrue(cache.has("CMAKE_C_COMPILER"))
        assertTrue(cache.has("CMAKE_ASM_COMPILER"))
        assertTrue(cache.has("OPENOCD_EXECUTABLE"))

        assertEquals(2, json.getAsJsonArray("buildPresets").size())
        assertEquals(2, json.getAsJsonArray("testPresets").size())
    }

    @Test
    fun `openocd paths are omitted when openocd is not configured`() {
        val result = manager.merge(null, Fixtures.config(), tools(openocd = false))
        val text = (result as PresetManager.MergeResult.Content).text
        assertFalse(text.contains("OPENOCD_EXECUTABLE"))
        assertFalse(text.contains("OPENOCD_SCRIPTS"))
    }

    @Test
    fun `existing user entries and unknown fields are preserved`() {
        val existing = """
            {
              "version": 6,
              "cmakeMinimumRequired": { "major": 3, "minor": 25, "patch": 0 },
              "configurePresets": [
                { "name": "user-preset", "binaryDir": "/tmp/user", "customField": { "a": 1 } }
              ],
              "buildPresets": [ { "name": "user-preset", "configurePreset": "user-preset" } ],
              "unknownTopLevel": { "keep": true }
            }
        """.trimIndent()
        val result = manager.merge(existing, Fixtures.config(), tools())
        val text = (result as PresetManager.MergeResult.Content).text
        val json = JsonParser.parseString(text).asJsonObject
        assertEquals(3, json.getAsJsonArray("configurePresets").size())
        val user = json.getAsJsonArray("configurePresets").first {
            it.asJsonObject.get("name").asString == "user-preset"
        }.asJsonObject
        assertEquals("/tmp/user", user.get("binaryDir").asString)
        assertEquals(1, user.getAsJsonObject("customField").get("a").asInt)
        assertTrue(json.getAsJsonObject("unknownTopLevel").get("keep").asBoolean)
        assertTrue(json.getAsJsonArray("buildPresets").any { it.asJsonObject.get("name").asString == "user-preset" })
    }

    @Test
    fun `merge is idempotent`() {
        val first = manager.merge(null, Fixtures.config(), tools()) as PresetManager.MergeResult.Content
        val second = manager.merge(first.text, Fixtures.config(), tools())
        assertTrue(second is PresetManager.MergeResult.Unchanged)
    }

    @Test
    fun `same name preset without owner marker is a conflict`() {
        val existing = """
            {
              "version": 6,
              "configurePresets": [ { "name": "gd32-assistant-debug", "binaryDir": "/tmp/mine" } ]
            }
        """.trimIndent()
        val result = manager.merge(existing, Fixtures.config(), tools())
        assertTrue(result is PresetManager.MergeResult.Conflict)
        assertTrue((result as PresetManager.MergeResult.Conflict).message.contains("gd32-assistant-debug"))
    }

    @Test
    fun `unsupported schema version is rejected`() {
        val existing = """{ "version": 5, "configurePresets": [] }"""
        val result = manager.merge(existing, Fixtures.config(), tools())
        assertTrue(result is PresetManager.MergeResult.Invalid)
        assertTrue((result as PresetManager.MergeResult.Invalid).message.contains("版本 5"))
    }

    @Test
    fun `invalid json is rejected`() {
        val result = manager.merge("{ nope", Fixtures.config(), tools())
        assertTrue(result is PresetManager.MergeResult.Invalid)
    }

    @Test
    fun `conflicting file is not modified`() {
        val project = Fixtures.tempDir()
        val target = project.resolve(PresetManager.FILE_NAME)
        val original = """{ "version": 6, "configurePresets": [ { "name": "gd32-assistant-debug" } ] }"""
        Files.writeString(target, original)
        val result = manager.writeToProject(project, Fixtures.config(), tools())
        assertTrue(result is PresetManager.WriteResult.Rejected)
        assertEquals(original, Files.readString(target))
        assertFalse(Files.exists(project.resolve(PresetManager.FILE_NAME + ".bak")))
    }

    @Test
    fun `writing creates a backup once and updates managed entries`() {
        val project = Fixtures.tempDir()
        val target = project.resolve(PresetManager.FILE_NAME)
        val original = """{ "version": 6, "configurePresets": [ { "name": "user" } ] }"""
        Files.writeString(target, original)

        val first = manager.writeToProject(project, Fixtures.config(), tools())
        assertTrue(first is PresetManager.WriteResult.Written)
        assertEquals(original, Files.readString(project.resolve("${PresetManager.FILE_NAME}.bak")))

        val second = manager.writeToProject(project, Fixtures.config(clock = ClockId.IRC8M_PLL120M), tools())
        assertTrue(second is PresetManager.WriteResult.Written)
        assertTrue(Files.readString(target).contains("IRC8M_PLL120M"))
    }

    @Test
    fun `probe selection is projected into the presets`() {
        val result = manager.merge(null, Fixtures.config(probe = ProbeId.CMSIS_DAP), tools())
        val json = JsonParser.parseString((result as PresetManager.MergeResult.Content).text).asJsonObject
        val cache = json.getAsJsonArray("configurePresets")[0].asJsonObject.getAsJsonObject("cacheVariables")
        assertEquals("cmsis-dap", cache.get("GD32_PROBE").asString)
    }

    @Test
    fun `empty tool paths are not written`() {
        val emptyTools = ToolchainSnapshot()
        val result = manager.merge(null, Fixtures.config(), emptyTools)
        val cache = JsonParser.parseString((result as PresetManager.MergeResult.Content).text)
            .asJsonObject.getAsJsonArray("configurePresets")[0].asJsonObject.getAsJsonObject("cacheVariables")
        assertFalse(cache.has("ARM_GCC_ROOT"))
        assertFalse(cache.has("CMAKE_C_COMPILER"))
        assertEquals("IRC8M", cache.get("GD32_CLOCK").asString)
    }
}
