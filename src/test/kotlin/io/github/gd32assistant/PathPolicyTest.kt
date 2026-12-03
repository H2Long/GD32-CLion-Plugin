package io.github.gd32assistant

import io.github.gd32assistant.domain.PathPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

class PathPolicyTest {

    @Test
    fun `project names support spaces and CJK`() {
        assertTrue(PathPolicy.validateProjectName("我的 GD32 工程").isEmpty())
        assertTrue(PathPolicy.validateProjectName("blink-test 1").isEmpty())
    }

    @Test
    fun `project names reject separators and template-unsafe characters`() {
        assertTrue(PathPolicy.validateProjectName("a/b").isNotEmpty())
        assertTrue(PathPolicy.validateProjectName("a\\b").isNotEmpty())
        assertTrue(PathPolicy.validateProjectName("a;b").isNotEmpty())
        assertTrue(PathPolicy.validateProjectName("a{b}").isNotEmpty())
        assertTrue(PathPolicy.validateProjectName("..").isNotEmpty())
        assertTrue(PathPolicy.validateProjectName("   ").isNotEmpty())
    }

    @Test
    fun `target directory accepts a new directory with spaces and CJK`() {
        val parent = Fixtures.tempDir("gd32 空格 ")
        val target = parent.resolve("我的 板级工程")
        assertTrue(PathPolicy.validateTargetDirectory(target).isEmpty())
    }

    @Test
    fun `target directory rejects relative paths`() {
        val issues = PathPolicy.validateTargetDirectory(Path.of("relative/dir"))
        assertEquals("目标目录", issues.single().field)
    }

    @Test
    fun `target directory rejects a missing parent`() {
        val issues = PathPolicy.validateTargetDirectory(Path.of("/nonexistent-parent-xyz/child"))
        assertTrue(issues.isNotEmpty())
    }

    @Test
    fun `target directory rejects non-empty directories`() {
        val parent = Fixtures.tempDir()
        val target = parent.resolve("existing")
        Fixtures.createFile(target.resolve("user.txt"), "keep me")
        val issues = PathPolicy.validateTargetDirectory(target)
        assertEquals("目标目录", issues.single().field)
        assertTrue(issues.single().message.contains("非空"))
    }

    @Test
    fun `target directory rejects symbolic links`() {
        val parent = Fixtures.tempDir()
        val real = parent.resolve("real-empty")
        Files.createDirectories(real)
        val link = parent.resolve("link")
        Files.createSymbolicLink(link, real)
        val issues = PathPolicy.validateTargetDirectory(link)
        assertTrue(issues.any { it.message.contains("符号链接") })
    }

    @Test
    fun `template relative paths reject absolute and traversal forms`() {
        assertNull(PathPolicy.validateTemplateRelativePath("src/main.c"))
        assertNotNull(PathPolicy.validateTemplateRelativePath("/etc/passwd"))
        assertNotNull(PathPolicy.validateTemplateRelativePath("../escape.txt"))
        assertNotNull(PathPolicy.validateTemplateRelativePath("a/../../b"))
        assertNotNull(PathPolicy.validateTemplateRelativePath(""))
        assertNotNull(PathPolicy.validateTemplateRelativePath("C:/x"))
    }

    @Test
    fun `tool paths require absolute paths and reject Tcl-breaking characters`() {
        assertTrue(PathPolicy.validateToolPath("CMake", "").isEmpty())
        assertTrue(PathPolicy.validateToolPath("CMake", "/opt/我的 工具/cmake", mustExist = false).isEmpty())
        assertTrue(PathPolicy.validateToolPath("CMake", "relative/cmake", mustExist = false).isNotEmpty())
        assertTrue(PathPolicy.validateToolPath("CMake", "/opt/{x}/cmake", mustExist = false).isNotEmpty())
        assertTrue(PathPolicy.validateToolPath("CMake", "/opt/a;b/cmake", mustExist = false).isNotEmpty())
    }
}
