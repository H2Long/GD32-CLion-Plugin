package io.github.gd32assistant

import io.github.gd32assistant.configuration.ProjectConfigurationTransaction
import io.github.gd32assistant.domain.ProjectConfigStore
import io.github.gd32assistant.template.PresetManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** V2-U05: two-file configuration transaction, external-change conflicts, rollback and recovery. */
class ConfigurationTransactionTest {

    private val transaction = ProjectConfigurationTransaction()
    private val project = Fixtures.tempDir()

    private fun applyTo(config: io.github.gd32assistant.domain.ProjectConfig = Fixtures.config()): ProjectConfigurationTransaction.Result {
        val (configStamp, presetsStamp) = transaction.stamp(project)
        return transaction.apply(project, config, Fixtures.tools(), configStamp, presetsStamp)
    }

    @Test
    fun `applies both files and keeps user preset entries`() {
        Files.createDirectories(project.resolve(".gd32"))
        Files.writeString(project.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH), ProjectConfigStore().buildJson(Fixtures.config()))
        val target = project.resolve(PresetManager.FILE_NAME)
        Files.writeString(
            target,
            """
            {"version":6,"configurePresets":[],"buildPresets":[],"testPresets":[],
             "vendor":{"owner":"user"},"configurePresets":[{"name":"user-preset","binaryDir":"./x"}]}
            """.trimIndent(),
        )
        val result = applyTo(Fixtures.config().copy(probeId = io.github.gd32assistant.domain.ProbeId.CMSIS_DAP))
        assertTrue("unexpected: $result", result is ProjectConfigurationTransaction.Result.Success)
        val presets = Files.readString(target)
        assertTrue(presets.contains("user-preset"))
        assertTrue(presets.contains("gd32-assistant-debug"))
        val text = Files.readString(project.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH))
        assertTrue(text.contains("cmsis-dap"))
    }

    @Test
    fun `external config change is a conflict and writes nothing`() {
        Files.createDirectories(project.resolve(".gd32"))
        val configPath = project.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH)
        Files.writeString(configPath, ProjectConfigStore().buildJson(Fixtures.config()))
        val (configStamp, presetsStamp) = transaction.stamp(project)
        // Someone edits the file after the draft was loaded.
        Files.writeString(configPath, ProjectConfigStore().buildJson(Fixtures.config().copy(clockId = io.github.gd32assistant.domain.ClockId.HXTAL_8M_PLL120M)))
        val before = Files.readString(configPath)
        val result = transaction.apply(
            project,
            Fixtures.config().copy(probeId = io.github.gd32assistant.domain.ProbeId.CMSIS_DAP),
            Fixtures.tools(),
            configStamp,
            presetsStamp,
        )
        assertTrue(result is ProjectConfigurationTransaction.Result.Conflict)
        assertEquals(before, Files.readString(configPath))
    }

    @Test
    fun `user preset with the managed name is a conflict`() {
        Files.createDirectories(project.resolve(".gd32"))
        Files.writeString(project.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH), ProjectConfigStore().buildJson(Fixtures.config()))
        Files.writeString(
            project.resolve(PresetManager.FILE_NAME),
            """
            {"version":6,"configurePresets":[{"name":"gd32-assistant-debug","binaryDir":"./user"}],
             "buildPresets":[],"testPresets":[]}
            """.trimIndent(),
        )
        val result = applyTo()
        assertTrue(result is ProjectConfigurationTransaction.Result.Conflict)
        val presets = Files.readString(project.resolve(PresetManager.FILE_NAME))
        assertTrue(presets.contains("./user"))
    }

    @Test
    fun `failed second write rolls the first file back`() {
        Files.createDirectories(project.resolve(".gd32"))
        Files.writeString(project.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH), ProjectConfigStore().buildJson(Fixtures.config()))
        // Make the presets destination impossible to replace with a file.
        val presetsDir = project.resolve(PresetManager.FILE_NAME)
        Files.createDirectories(presetsDir)
        Files.writeString(presetsDir.resolve("keep.txt"), "keep")
        val before = Files.readString(project.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH))
        val result = applyTo(Fixtures.config().copy(probeId = io.github.gd32assistant.domain.ProbeId.CMSIS_DAP))
        assertTrue("expected failure, got $result", result is ProjectConfigurationTransaction.Result.Failed)
        assertEquals(before, Files.readString(project.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH)))
        assertTrue(Files.isRegularFile(presetsDir.resolve("keep.txt")))
    }

    @Test
    fun `recovery restores an interrupted transaction`() {
        Files.createDirectories(project.resolve(".gd32/txn"))
        val configPath = project.resolve(ProjectConfigStore.MARKER_RELATIVE_PATH)
        Files.writeString(configPath, "new-content")
        Files.writeString(project.resolve(".gd32/txn/project.json.bak"), "old-content")
        Files.writeString(
            project.resolve(".gd32/txn/journal.json"),
            """{"projectRoot":"${project}","configExisted":true,"presetsExisted":false}""",
        )
        val message = transaction.recoverIfNeeded(project)
        assertTrue(message != null)
        assertEquals("old-content", Files.readString(configPath))
        assertFalse(Files.exists(project.resolve(".gd32/txn/journal.json")))
    }
}
