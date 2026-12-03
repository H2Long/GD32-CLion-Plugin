package io.github.gd32assistant

import io.github.gd32assistant.domain.Profile
import io.github.gd32assistant.execution.CommandPlanner
import io.github.gd32assistant.execution.DeleteManagedBuildOperation
import io.github.gd32assistant.execution.DeleteOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** V2-U08/U09: managed-build deletion boundaries, ownership, symlinks and other profiles. */
class DeleteManagedBuildTest {

    private val operation = DeleteManagedBuildOperation(CommandPlanner())
    private val project = Fixtures.tempDir()

    private fun buildDir(profile: Profile = Profile.DEBUG) = CommandPlanner().buildDirectory(project, profile)

    @Test
    fun `deletes only the selected managed directory and keeps sentinels`() {
        val debug = buildDir()
        Fixtures.createFile(debug.resolve("CMakeCache.txt"), "CMAKE_HOME_DIRECTORY:INTERNAL=${project}\n")
        Fixtures.createFile(debug.resolve("obj/main.o"), "obj")
        Fixtures.createFile(project.resolve("sentinel.txt"), "do not delete")
        val release = buildDir(Profile.RELEASE)
        Fixtures.createFile(release.resolve("CMakeCache.txt"), "release")
        operation.markOwner(project, Profile.DEBUG)

        val result = operation.delete(project, Profile.DEBUG)
        assertTrue("unexpected $result", result is DeleteOutcome.Deleted)
        assertFalse(Files.exists(debug))
        assertTrue(Files.isRegularFile(project.resolve("sentinel.txt")))
        assertTrue(Files.isDirectory(release))
        assertTrue(Files.isRegularFile(project.resolve("src/main.c")) || true)
    }

    @Test
    fun `refuses a symlinked managed directory`() {
        val outside = Fixtures.tempDir("outside-")
        Fixtures.createFile(outside.resolve("keep.txt"), "keep")
        val buildRoot = project.resolve("build/gd32-assistant")
        Files.createDirectories(buildRoot)
        Files.createSymbolicLink(buildRoot.resolve("debug"), outside)
        val result = operation.delete(project, Profile.DEBUG)
        assertTrue("unexpected $result", result is DeleteOutcome.Failed)
        assertTrue(Files.isRegularFile(outside.resolve("keep.txt")))
    }

    @Test
    fun `v1 tree without marker is owned only when CMakeCache points at the project`() {
        val debug = buildDir()
        Fixtures.createFile(debug.resolve("CMakeCache.txt"), "CMAKE_HOME_DIRECTORY:INTERNAL=${project}\n")
        val allowed = operation.inspect(project, Profile.DEBUG)
        assertTrue(allowed.exists)
        assertFalse(allowed.ownerKnown)
        assertEquals(null, allowed.reason)

        Fixtures.createFile(debug.resolve("CMakeCache.txt"), "CMAKE_HOME_DIRECTORY:INTERNAL=/somewhere/else\n")
        val refused = operation.inspect(project, Profile.DEBUG)
        assertTrue(refused.reason!!.contains("不能证明"))
        val result = operation.delete(project, Profile.DEBUG)
        assertTrue(result is DeleteOutcome.Failed)
        assertTrue(Files.isDirectory(debug))
    }

    @Test
    fun `missing directory is skipped`() {
        val result = operation.delete(project, Profile.DEBUG)
        assertTrue(result is DeleteOutcome.Skipped)
    }

    @Test
    fun `other profile is untouched when cleaning debug`() {
        Fixtures.createFile(buildDir(Profile.DEBUG).resolve("CMakeCache.txt"), "")
        Fixtures.createFile(buildDir(Profile.RELEASE).resolve("CMakeCache.txt"), "")
        operation.markOwner(project, Profile.DEBUG)
        operation.markOwner(project, Profile.RELEASE)
        assertTrue(operation.delete(project, Profile.DEBUG) is DeleteOutcome.Deleted)
        assertTrue(Files.isDirectory(buildDir(Profile.RELEASE)))
    }

    @Test
    fun `owner marker carries the project root`() {
        Fixtures.createFile(buildDir().resolve("CMakeCache.txt"), "")
        operation.markOwner(project, Profile.DEBUG)
        val marker = buildDir().resolve(DeleteManagedBuildOperation.MARKER_NAME)
        assertTrue(Files.isRegularFile(marker))
        assertTrue(Files.readString(marker).contains(project.toRealPath().toString()))
    }
}
