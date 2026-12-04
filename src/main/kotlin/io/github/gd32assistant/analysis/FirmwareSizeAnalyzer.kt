package io.github.gd32assistant.analysis

import io.github.gd32assistant.domain.DeviceDefinition
import io.github.gd32assistant.domain.CommandSpec
import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.execution.DefaultProcessRunner
import io.github.gd32assistant.execution.ProcessRunner
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

data class SectionSize(
    val name: String,
    val address: Long,
    val size: Long,
    val flags: String,
    val type: String,
)

data class SymbolSize(
    val name: String,
    val address: Long,
    val size: Long,
    val type: String,
    val region: String,
)

/**
 * ELF size report with an explicit accounting policy:
 * - Flash allocated = `.text` + `.data` (data initializers live in Flash even though their VMA is RAM);
 * - RAM static = `.data` + `.bss` - `.stack_reservation`;
 * - stack is the template's 2 KiB reservation, counted once, separately;
 * - heap and the live stack are not measured.
 *
 * The analyzer uses the `arm-none-eabi-size`, `readelf` and `nm` programs from the configured
 * toolchain, so a report always matches the actual ELF and never the ELF file's disk size.
 */
class FirmwareSizeAnalyzer(
    private val runner: ProcessRunner = DefaultProcessRunner(),
) {

    data class Result(val report: SizeReport?, val error: String? = null) {
        val ok: Boolean get() = report != null
    }

    data class SizeSummary(val text: Long, val data: Long, val bss: Long)

    fun analyze(elf: Path, tools: ToolchainSnapshot, device: DeviceDefinition? = null, isCancelled: () -> Boolean = { false }): Result {
        if (isCancelled()) return Result(null, "已取消大小分析")
        if (!Files.isRegularFile(elf)) return Result(null, "ELF 不存在：$elf")
        if (!tools.hasArmGcc) return Result(null, "未配置 Arm GNU Toolchain，无法分析 ELF")
        val bin = Path.of(tools.armGccRoot, "bin")
        val sizeExe = bin.resolve("arm-none-eabi-size")
        val readelfExe = bin.resolve("arm-none-eabi-readelf")
        val nmExe = bin.resolve("arm-none-eabi-nm")
        if (!Files.isExecutable(sizeExe)) return Result(null, "找不到 $sizeExe")
        if (!Files.isExecutable(readelfExe)) return Result(null, "找不到 $readelfExe")

        val sizeText = runCapture(sizeExe.toString(), listOf("-A", elf.toString()), elf.parent, isCancelled)?.text
            ?: return Result(null, "运行 size 失败")
        val readelf = runCapture(readelfExe.toString(), listOf("-S", "-W", elf.toString()), elf.parent, isCancelled)
            ?: return Result(null, "运行 readelf 失败")
        val nm = if (Files.isExecutable(nmExe)) {
            runCapture(nmExe.toString(), listOf("-S", "--defined-only", "--print-size", elf.toString()), elf.parent, isCancelled)
        } else {
            null
        }
        if (isCancelled()) return Result(null, "已取消大小分析")
        return buildReport(elf, sizeText, readelf.text, nm?.text.orEmpty(), device)
    }

    fun buildReport(elf: Path, sizeText: String, readelfText: String, nmText: String, device: DeviceDefinition? = null): Result {
        val summary = parseSize(sizeText, elf.fileName.toString())
            ?: return Result(null, "无法从 size 输出解析 text/data/bss")
        val sections = parseSections(readelfText)
        val stack = sections.firstOrNull { it.name == ".stack_reservation" }?.size ?: 2048L
        val flashTotal = device?.flashBytes ?: FLASH_BYTES
        val ramTotal = device?.ramBytes ?: RAM_BYTES
        val flashUsed = summary.text + summary.data
        val ramStatic = summary.data + (summary.bss - stack).coerceAtLeast(0)
        val symbols = parseSymbols(nmText, sections, device)
        val report = SizeReport(
            elfPath = elf.toString(),
            elfSha256 = sha256(elf),
            elfBytesOnDisk = runCatching { Files.size(elf) }.getOrDefault(0L),
            builtAtMillis = runCatching { Files.getLastModifiedTime(elf).toMillis() }.getOrNull(),
            flashTotal = flashTotal,
            ramTotal = ramTotal,
            flashUsed = flashUsed,
            ramStatic = ramStatic,
            stackReservation = stack,
            textBytes = summary.text,
            dataBytes = summary.data,
            bssBytes = summary.bss,
            sections = sections,
            topSymbols = symbols.take(TOP_SYMBOLS),
            notes = listOf(
                "Flash 已分配 = .text + .data（data 初值占用 Flash）；未用 ELF 文件大小。",
                "RAM 静态 = .data + (.bss - .stack_reservation)；栈 ${stack / 1024} KiB 单独计入。",
                "堆、动态栈和运行时峰值未测量；未归类字节保持为未知，不强行并入某段。",
            ),
        )
        return Result(report)
    }

    fun parseSize(text: String, elfName: String): SizeSummary? {
        // `size -A` prints sections; the default `size` line is `text data bss dec hex filename`.
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (line in lines.reversed()) {
            val parts = line.split(Regex("\\s+"))
            if (parts.size >= 4 && parts[0].toLongOrNull() != null && parts[1].toLongOrNull() != null &&
                parts[2].toLongOrNull() != null
            ) {
                if (parts.last().endsWith(elfName) || parts.size == 4) {
                    return SizeSummary(parts[0].toLong(), parts[1].toLong(), parts[2].toLong())
                }
            }
        }
        // `size -A` section lines: name size addr...
        var textBytes = 0L
        var dataBytes = 0L
        var bssBytes = 0L
        for (line in lines) {
            val parts = line.split(Regex("\\s+"))
            if (parts.isEmpty()) continue
            val size = parts.getOrNull(1)?.toLongOrNull() ?: continue
            when (parts[0]) {
                ".text", ".rodata", ".isr_vector" -> textBytes += size
                ".data" -> dataBytes += size
                ".bss", ".noinit", ".stack_reservation" -> bssBytes += size
            }
        }
        return if (textBytes + dataBytes + bssBytes > 0) SizeSummary(textBytes, dataBytes, bssBytes) else null
    }

    fun parseSections(readelfText: String): List<SectionSize> {
        val result = mutableListOf<SectionSize>()
        val regex = Regex("^\\s*\\[\\s*\\d+\\]\\s+(\\S+)\\s+(\\S+)\\s+([0-9a-fA-F]+)\\s+[0-9a-fA-F]+\\s+([0-9a-fA-F]+)\\s+\\S*\\s*(.*)$")
        for (line in readelfText.lines()) {
            val match = regex.find(line) ?: continue
            val name = match.groupValues[1]
            val type = match.groupValues[2]
            val address = match.groupValues[3].toLongOrNull(16) ?: 0
            val size = match.groupValues[4].toLongOrNull(16) ?: 0
            val flags = match.groupValues[5].trim()
            if (size == 0L) continue
            result += SectionSize(name, address, size, flags, type)
        }
        return result
    }

    fun parseSymbols(nmText: String, sections: List<SectionSize>, device: DeviceDefinition? = null): List<SymbolSize> {
        val symbols = mutableListOf<SymbolSize>()
        for (line in nmText.lines()) {
            val parts = line.trim().split(Regex("\\s+"), limit = 4)
            if (parts.size < 4) continue
            val address = parts[0].toLongOrNull(16) ?: continue
            val size = parts[1].toLongOrNull(16) ?: continue
            if (size <= 0) continue
            val type = parts[2]
            val name = parts[3]
            symbols += SymbolSize(name, address, size, type, regionFor(address, sections, device))
        }
        return symbols.sortedByDescending { it.size }
    }

    private fun regionFor(address: Long, sections: List<SectionSize>, device: DeviceDefinition?): String {
        sections.firstOrNull { address >= it.address && it.size > 0 && address < it.address + it.size }?.let {
            return it.name
        }
        return when {
            address >= FLASH_ORIGIN && address < FLASH_ORIGIN + (device?.flashBytes ?: FLASH_BYTES) -> "FLASH?"
            address >= RAM_ORIGIN && address < RAM_ORIGIN + (device?.ramBytes ?: RAM_BYTES) -> "RAM?"
            else -> "UNKNOWN"
        }
    }

    private fun runCapture(exe: String, args: List<String>, cwd: Path, isCancelled: () -> Boolean): CommandResultText? {
        if (isCancelled()) return null
        val log = Files.createTempFile("gd32-size-", ".log")
        return try {
            val result = runner.run(
                CommandSpec(
                    name = "size ${args.joinToString(" ")}",
                    executable = exe,
                    args = args,
                    workingDirectory = cwd.toString(),
                    timeoutMillis = 2 * 60 * 1000,
                ),
                logFile = log,
                isCancelled = isCancelled,
            )
            if (result.outcome != Outcome.SUCCESS || isCancelled()) {
                null
            } else {
                CommandResultText(result.boundedTail, Files.readString(log, StandardCharsets.UTF_8))
            }
        } catch (e: Throwable) {
            null
        } finally {
            runCatching { Files.deleteIfExists(log) }
        }
    }

    private data class CommandResultText(val tail: String, val text: String)

    companion object {
        const val FLASH_ORIGIN = 0x08000000L
        const val FLASH_BYTES = 256L * 1024
        const val RAM_ORIGIN = 0x20000000L
        const val RAM_BYTES = 48L * 1024
        const val TOP_SYMBOLS = 20

        fun sha256(path: Path): String {
            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
