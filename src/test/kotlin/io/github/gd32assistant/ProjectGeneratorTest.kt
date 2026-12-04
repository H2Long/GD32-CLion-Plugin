package io.github.gd32assistant

import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.ProjectConfigStore
import io.github.gd32assistant.domain.ValidationException
import io.github.gd32assistant.template.PresetManager
import io.github.gd32assistant.template.ProjectGenerator
import io.github.gd32assistant.template.ResourceTemplateSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files

class ProjectGeneratorTest {

    private val source = ResourceTemplateSource("gd32f303cc-v1")
    private val generator = ProjectGenerator(source)

    private fun request(
        name: String = "我的 GD32 工程",
        parent: java.nio.file.Path = Fixtures.tempDir("gd32 parent "),
        clock: ClockId = ClockId.IRC8M,
    ) = ProjectGenerator.Request(name, parent, Fixtures.config(clock = clock), Fixtures.tools())

    @Test
    fun `generates a complete project from packaged resources`() {
        val result = generator.generate(request())

        assertTrue(Files.isDirectory(result.projectRoot))
        assertTrue(result.fileCount >= source.manifest().files.size + 2)
        for (file in source.manifest().files) {
            val output = ProjectGenerator.outputPathFor(file.path)
            assertTrue("missing $output", Files.isRegularFile(result.projectRoot.resolve(output)))
        }
        assertTrue(Files.isRegularFile(result.projectRoot.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH)))
        assertTrue(Files.isRegularFile(result.projectRoot.resolve(PresetManager.FILE_NAME)))
        assertTrue(Files.isRegularFile(result.projectRoot.resolve("third_party/LICENSE")))
        assertTrue(result.presetsWritten)
        assertTrue(Files.isRegularFile(result.projectRoot.resolve(".gitignore")))

        val marker = Files.readString(result.projectRoot.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH))
        assertFalse(marker.contains("/home/"))
        assertFalse(marker.contains("cmake"))
        assertEquals("gd32f303cc-v1", ProjectConfigStore().load(result.projectRoot)
            .let { (it as ProjectConfigStore.LoadResult.Success).config.templateId })
    }

    @Test
    fun `adoption recognises CCT6 but rejects a variant memory map`() {
        val base = generator.generate(request(name = "legacy-cct6")).projectRoot
        assertTrue(io.github.gd32assistant.template.LegacyTemplateAdoption.recognizes(base))
        val variant = generator.generate(request(name = "variant-cbt6").let {
            it.copy(config = it.config.copy(deviceId = "gd32f303cbt6"))
        }).projectRoot
        assertFalse(io.github.gd32assistant.template.LegacyTemplateAdoption.recognizes(variant))
        Files.writeString(base.resolve("ld/gd32f303cct6.ld"), "custom memory layout")
        assertFalse(io.github.gd32assistant.template.LegacyTemplateAdoption.recognizes(base))
    }

    @Test
    fun `unknown chip cannot produce a default chip project`() {
        val parent = Fixtures.tempDir()
        val req = request(name = "unsupported-chip", parent = parent).let {
            it.copy(config = it.config.copy(deviceId = "gd32f103c8t6"))
        }
        try {
            generator.generate(req)
            fail("unknown chip must be rejected")
        } catch (_: ValidationException) {
            assertFalse(Files.exists(req.targetDirectory))
            Files.newDirectoryStream(parent).use { assertFalse(it.iterator().hasNext()) }
        }
    }

    @Test
    fun `project name with spaces and CJK works`() {
        val result = generator.generate(request(name = "板级 测试 1"))
        assertTrue(result.projectRoot.fileName.toString() == "板级 测试 1")
    }

    @Test
    fun `non empty target is never touched`() {
        val parent = Fixtures.tempDir()
        val target = parent.resolve("taken")
        Fixtures.createFile(target.resolve("user.c"), "int main(void){return 0;}")
        val before = Files.readString(target.resolve("user.c"))
        try {
            generator.generate(request(name = "taken", parent = parent))
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertTrue(e.issues.any { it.message.contains("非空") })
        }
        assertEquals(before, Files.readString(target.resolve("user.c")))
        assertFalse(Files.exists(target.resolve("CMakeLists.txt")))
    }

    @Test
    fun `existing empty target is replaced atomically`() {
        val parent = Fixtures.tempDir()
        val target = parent.resolve("empty-target")
        Files.createDirectories(target)
        val result = generator.generate(request(name = "empty-target", parent = parent))
        assertEquals(target, result.projectRoot)
        assertTrue(Files.isRegularFile(target.resolve("CMakeLists.txt")))
    }

    @Test
    fun `cancellation leaves no staging or partial project`() {
        val parent = Fixtures.tempDir()
        var seen = 0
        try {
            generator.generate(request(name = "cancelled", parent = parent)) {
                seen++
                seen > 5
            }
            fail("expected CancelledException")
        } catch (e: ProjectGenerator.CancelledException) {
            // expected
        }
        assertFalse(Files.exists(parent.resolve("cancelled")))
        Files.newDirectoryStream(parent).use { stream ->
            assertFalse(stream.any { it.fileName.toString().startsWith(".gd32-assistant-staging-") })
        }
    }

    @Test
    fun `template hardware config is preserved`() {
        val result = generator.generate(request(clock = ClockId.HXTAL_8M_PLL120M))
        val presets = Files.readString(result.projectRoot.resolve(PresetManager.FILE_NAME))
        assertTrue(presets.contains("\"GD32_CLOCK\" : \"HXTAL_8M_PLL120M\"") || presets.contains("\"GD32_CLOCK\": \"HXTAL_8M_PLL120M\""))
        assertTrue(result.warnings.any { it.contains("8 MHz 晶振") })
        assertTrue(Files.readString(result.projectRoot.resolve("CMakePresets.json")).contains("\"minor\": 25"))
        // The reference toolchain made gdb required; the template copy must not.
        val toolchain = Files.readString(result.projectRoot.resolve("cmake/arm-none-eabi.cmake"))
        assertFalse(toolchain.contains("IN ITEMS ar ranlib objcopy objdump size nm readelf gdb"))
    }

    @Test
    fun `generation is refused for an unsupported template id`() {
        val bad = ProjectGenerator.Request(
            "x",
            Fixtures.tempDir(),
            Fixtures.config().copy(templateId = "other-template"),
            Fixtures.tools(),
        )
        try {
            generator.generate(bad)
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertTrue(e.issues.single().message.contains("other-template"))
        }
    }
}
