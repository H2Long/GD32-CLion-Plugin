package io.github.gd32assistant.tools

/** Immutable tool path snapshot captured when a task starts. */
data class ToolchainSnapshot(
    val cmakeExecutable: String = "",
    val ctestExecutable: String = "",
    val ninjaExecutable: String = "",
    val pythonExecutable: String = "",
    val armGccRoot: String = "",
    val armGdbExecutable: String = "",
    val openocdExecutable: String = "",
    val openocdScripts: String = "",
) {
    val hasCmake: Boolean get() = cmakeExecutable.isNotEmpty()
    val hasNinja: Boolean get() = ninjaExecutable.isNotEmpty()
    val hasPython: Boolean get() = pythonExecutable.isNotEmpty()
    val hasArmGcc: Boolean get() = armGccRoot.isNotEmpty()
    val hasOpenOcd: Boolean get() = openocdExecutable.isNotEmpty()
    val hasGdb: Boolean get() = armGdbExecutable.isNotEmpty()

    val armGccCompiler: String get() = if (hasArmGcc) "$armGccRoot/bin/arm-none-eabi-gcc" else ""

    /** Arm GDB that belongs to the configured GCC toolchain (falls back to the explicit setting). */
    fun resolvedGdb(): String = when {
        armGdbExecutable.isNotEmpty() -> armGdbExecutable
        hasArmGcc -> "$armGccRoot/bin/arm-none-eabi-gdb"
        else -> ""
    }

    /** CTest from the same CMake installation, unless the user configured a different one. */
    fun resolvedCtest(): String {
        if (ctestExecutable.isNotEmpty()) return ctestExecutable
        if (!hasCmake) return ""
        val binDir = java.io.File(cmakeExecutable).parentFile ?: return ""
        val candidate = java.io.File(binDir, "ctest")
        return if (candidate.isFile) candidate.absolutePath else ""
    }
}
