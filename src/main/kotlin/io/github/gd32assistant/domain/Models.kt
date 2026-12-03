package io.github.gd32assistant.domain

/** Supported build profiles. Each profile owns its own binary directory. */
enum class Profile(val id: String, val displayName: String) {
    DEBUG("debug", "Debug"),
    RELEASE("release", "Release");

    companion object {
        fun fromId(id: String): Profile? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

/** Clock selections supported by the bundled gd32f303cc-v1 template. */
enum class ClockId(val id: String, val displayName: String, val note: String) {
    IRC8M("IRC8M", "内部 IRC8M（8 MHz）", "默认，无需外部晶振"),
    IRC8M_PLL120M("IRC8M_PLL120M", "IRC8M + PLL 120 MHz", "内部 RC 经 PLL 到 120 MHz"),
    HXTAL_8M_PLL120M("HXTAL_8M_PLL120M", "HXTAL 8 MHz + PLL 120 MHz", "须确认板上晶振为 8 MHz");

    val requiresExternalCrystal: Boolean get() = this == HXTAL_8M_PLL120M

    companion object {
        fun fromId(id: String): ClockId? = entries.firstOrNull { it.id == id }
    }
}

/** Debug probes with an OpenOCD configuration shipped by the template. */
enum class ProbeId(val id: String, val displayName: String) {
    STLINK("stlink", "ST-Link"),
    CMSIS_DAP("cmsis-dap", "CMSIS-DAP");

    val configFile: String get() = "$id.cfg"

    companion object {
        fun fromId(id: String): ProbeId? = entries.firstOrNull { it.id == id }
    }
}

/** One source of a chip fact; shown in UI/documentation to keep claims traceable. */
data class Provenance(val kind: String, val url: String, val supports: String)

data class OpenOcdMetadata(
    val targetScript: String,
    val swdDpId: String,
    val flashSizeBytes: Long,
    val workAreaBytes: Long,
    val adapterSpeedKHz: Int,
    val hardwareVerified: Boolean,
)

/**
 * A fully validated chip description. All sizes are bytes; addresses are unsigned 32-bit values
 * stored in Long to avoid sign issues. Values come from the pinned device definition resource.
 */
data class DeviceDefinition(
    val schemaVersion: Int,
    val id: String,
    val displayName: String,
    val family: String,
    val packageName: String,
    val core: String,
    val fpu: String,
    val floatAbi: String,
    val cpuFlags: List<String>,
    val flashOrigin: Long,
    val flashBytes: Long,
    val ramOrigin: Long,
    val ramBytes: Long,
    val stackBytes: Long,
    val vectorWords: Int,
    val vendorDefine: String,
    val templateId: String,
    val supportedClocks: List<ClockId>,
    val defaultClock: ClockId,
    val supportedProbes: List<ProbeId>,
    val defaultProbe: ProbeId,
    val openocd: OpenOcdMetadata,
    val provenance: List<Provenance>,
) {
    val flashEndExclusive: Long get() = flashOrigin + flashBytes
    val ramEndExclusive: Long get() = ramOrigin + ramBytes
    val initialStackPointer: Long get() = ramEndExclusive
    val vectorBytes: Long get() = vectorWords.toLong() * 4

    /** Human readable, e.g. "256 KiB Flash / 48 KiB SRAM / Cortex-M4F". */
    val summary: String
        get() = "${flashBytes / 1024} KiB Flash / ${ramBytes / 1024} KiB SRAM / Cortex-M${
            core.substringAfter("cortex-m", "4").uppercase()
        }"
}

/** Portable project metadata written to `.gd32/project.json` (no machine paths). */
data class ProjectConfig(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val templateId: String,
    val templateVersion: String = TEMPLATE_VERSION,
    val deviceId: String,
    val clockId: ClockId,
    val probeId: ProbeId,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val TEMPLATE_VERSION = "1.0.0"
    }
}

/** Result of validating user input or files; message is user-facing Chinese. */
data class ValidationIssue(val field: String, val message: String) {
    override fun toString(): String = if (field.isEmpty()) message else "$field: $message"
}

class ValidationException(val issues: List<ValidationIssue>) :
    Exception(issues.joinToString("; ") { it.toString() })

/** Reference to one firmware artifact produced by a build. */
data class FirmwareArtifacts(
    val elf: String,
    val hex: String,
    val bin: String,
    val map: String,
)

enum class HardwareEffect { NONE, READ_ONLY_PROBE, WRITE_FLASH }

data class CommandSpec(
    val name: String,
    val executable: String,
    val args: List<String>,
    val workingDirectory: String,
    val environment: Map<String, String> = emptyMap(),
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    val hardwareEffect: HardwareEffect = HardwareEffect.NONE,
) {
    companion object {
        const val DEFAULT_TIMEOUT_MILLIS: Long = 30 * 60 * 1000
    }
}

enum class Outcome { SUCCESS, FAILED, CANCELLED, TIMED_OUT, SKIPPED }

data class CommandResult(
    val spec: CommandSpec,
    val exitCode: Int?,
    val outcome: Outcome,
    val startedAtMillis: Long,
    val durationMillis: Long,
    val logPath: String,
    val boundedTail: String = "",
) {
    val succeeded: Boolean get() = outcome == Outcome.SUCCESS && exitCode == 0
}

data class StepResult(
    val step: String,
    val result: CommandResult,
    val note: String = "",
)

/** Aggregated outcome of a multi-step task. Only write once, at the end of the task. */
data class TaskReport(
    val taskName: String,
    val steps: List<StepResult>,
    val finalOutcome: Outcome,
    val artifacts: FirmwareArtifacts? = null,
    val skippedChecks: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val message: String = "",
) {
    val allStepsSucceeded: Boolean
        get() = steps.isNotEmpty() && steps.all { it.result.succeeded }
}
