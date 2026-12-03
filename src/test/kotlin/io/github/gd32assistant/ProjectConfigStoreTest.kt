package io.github.gd32assistant

import io.github.gd32assistant.domain.ProjectConfigStore
import io.github.gd32assistant.domain.ProjectDetector
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.ProbeId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ProjectConfigStoreTest {

    private val store = ProjectConfigStore()

    @Test
    fun `round trip keeps only portable values`() {
        val root = Fixtures.tempDir()
        val config = Fixtures.config(clock = ClockId.HXTAL_8M_PLL120M, probe = ProbeId.CMSIS_DAP)
        store.save(root, config)
        val text = Files.readString(store.configPath(root))
        assertTrue(text.contains("\"clockId\": \"HXTAL_8M_PLL120M\""))
        assertTrue(text.contains("\"probeId\": \"cmsis-dap\""))
        assertFalse(text.contains("/home/"))
        assertFalse(text.contains("cmake"))
        val loaded = store.load(root) as ProjectConfigStore.LoadResult.Success
        assertEquals(config, loaded.config)
    }

    @Test
    fun `missing marker is reported as missing`() {
        assertEquals(ProjectConfigStore.LoadResult.Missing, store.load(Fixtures.tempDir()))
    }

    @Test
    fun `unknown schema is reported`() {
        val root = Fixtures.tempDir()
        val path = root.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH)
        Files.createDirectories(path.parent)
        Files.writeString(path, """{ "schemaVersion": 9, "deviceId": "x" }""")
        val result = store.load(root)
        assertTrue(result is ProjectConfigStore.LoadResult.Invalid)
        assertTrue((result as ProjectConfigStore.LoadResult.Invalid).reason.contains("schemaVersion"))
    }

    @Test
    fun `invalid clock is reported`() {
        val root = Fixtures.tempDir()
        val path = root.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH)
        Files.createDirectories(path.parent)
        Files.writeString(
            path,
            """{ "schemaVersion": 1, "templateId": "gd32f303cc-v1", "deviceId": "gd32f303cct6", "clockId": "FAST", "probeId": "stlink" }""",
        )
        val result = store.load(root)
        assertTrue(result is ProjectConfigStore.LoadResult.Invalid)
        assertTrue((result as ProjectConfigStore.LoadResult.Invalid).reason.contains("clockId"))
    }

    @Test
    fun `detector recognises a generated project marker`() {
        val root = Fixtures.tempDir()
        store.save(root, Fixtures.config())
        for (relative in ProjectDetector.REQUIRED_FILES) {
            Fixtures.createFile(root.resolve(relative), "x")
        }
        val detector = ProjectDetector(DeviceRepository.fromResources())
        val detection = detector.detect(root)
        assertTrue(detection is ProjectDetector.Detection.Supported)
        assertEquals("gd32f303cct6", (detection as ProjectDetector.Detection.Supported).config.deviceId)
    }

    @Test
    fun `plain cmake directory is not claimed`() {
        val root = Fixtures.tempDir()
        Fixtures.createFile(root.resolve("CMakeLists.txt"), "project(x)")
        val detection = ProjectDetector(DeviceRepository.fromResources()).detect(root)
        assertTrue(detection is ProjectDetector.Detection.Unsupported)
    }

    @Test
    fun `missing template files corrupts detection`() {
        val root = Fixtures.tempDir()
        store.save(root, Fixtures.config())
        Fixtures.createFile(root.resolve("CMakeLists.txt"), "project(x)")
        val detection = ProjectDetector(DeviceRepository.fromResources()).detect(root)
        assertTrue(detection is ProjectDetector.Detection.Corrupt)
        assertTrue((detection as ProjectDetector.Detection.Corrupt).reason.contains("缺失"))
    }
}
