package io.github.gd32assistant.tools

import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * Best-effort suggestions for the settings page. Suggestions never overwrite a value the user has
 * already saved; the UI only fills fields that are still empty and always shows what was found.
 */
object AutoDetect {

    fun suggest(): ToolchainSnapshot {
        val cmake = findOnPath("cmake") ?: firstExisting("/usr/bin/cmake", "/usr/local/bin/cmake")
        val ctest = cmake?.let { cmakeBinSibling(it, "ctest") }
        val ninja = findOnPath("ninja") ?: firstExisting("/usr/bin/ninja", "/usr/local/bin/ninja")
        val python = findOnPath("python3") ?: firstExisting("/usr/bin/python3")
        val gccRoot = findArmGccRoot()
        val gdb = findOnPath("arm-none-eabi-gdb")
            ?: gccRoot?.let { "$it/bin/arm-none-eabi-gdb" }?.takeIf { File(it).isFile }
        val openocd = firstExisting("/usr/bin/openocd") ?: findOnPath("openocd")
        val scripts = listOf(
            "/usr/share/openocd/scripts",
            "/usr/local/share/openocd/scripts",
        ).firstOrNull { Files.isDirectory(Path.of(it)) }

        return ToolchainSnapshot(
            cmakeExecutable = cmake.orEmpty(),
            ctestExecutable = ctest.orEmpty(),
            ninjaExecutable = ninja.orEmpty(),
            pythonExecutable = python.orEmpty(),
            armGccRoot = gccRoot.orEmpty(),
            armGdbExecutable = gdb.orEmpty(),
            openocdExecutable = openocd.orEmpty(),
            openocdScripts = scripts.orEmpty(),
        )
    }

    fun findOnPath(name: String): String? {
        val path = System.getenv("PATH").orEmpty()
        for (dir in path.split(File.pathSeparatorChar)) {
            if (dir.isBlank()) continue
            val candidate = File(dir, name)
            if (candidate.isFile && candidate.canExecute()) return candidate.absolutePath
        }
        return null
    }

    fun findArmGccRoot(): String? {
        findOnPath("arm-none-eabi-gcc")?.let { compiler ->
            // ARM_GCC_ROOT is the directory that contains bin/, not bin/ itself.
            return File(compiler).parentFile?.parentFile?.absolutePath ?: File(compiler).parentFile?.absolutePath
        }
        // Common container/installer locations, scanned shallowly on purpose.
        val candidates = mutableListOf<String>()
        for (base in listOf("/opt/st", "/opt", "/usr/local")) {
            val dir = File(base)
            if (!dir.isDirectory) continue
            dir.listFiles()?.forEach { child ->
                candidates += child.absolutePath
                if (child.isDirectory) {
                    child.listFiles()?.forEach { grandChild ->
                        candidates += grandChild.absolutePath
                    }
                }
            }
        }
        return candidates.firstOrNull { File(it, "bin/arm-none-eabi-gcc").let { c -> c.isFile && c.canExecute() } }
    }

    private fun cmakeBinSibling(cmake: String, sibling: String): String? {
        val dir = File(cmake).parentFile ?: return null
        val candidate = File(dir, sibling)
        return if (candidate.isFile) candidate.absolutePath else null
    }

    private fun firstExisting(vararg paths: String): String? =
        paths.firstOrNull { File(it).isFile && File(it).canExecute() }
}
