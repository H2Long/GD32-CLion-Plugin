package io.github.gd32assistant.analysis

/** Immutable result of one ELF analysis. All sizes are bytes. */
data class SizeReport(
    val elfPath: String,
    val elfSha256: String,
    val elfBytesOnDisk: Long,
    val builtAtMillis: Long?,
    val flashTotal: Long,
    val ramTotal: Long,
    val flashUsed: Long,
    val ramStatic: Long,
    val stackReservation: Long,
    val textBytes: Long,
    val dataBytes: Long,
    val bssBytes: Long,
    val sections: List<SectionSize>,
    val topSymbols: List<SymbolSize>,
    val notes: List<String>,
) {
    val flashPercent: Double get() = if (flashTotal == 0L) 0.0 else flashUsed * 100.0 / flashTotal
    val ramPercent: Double get() = if (ramTotal == 0L) 0.0 else (ramStatic + stackReservation) * 100.0 / ramTotal
    val unknownFlashBytes: Long
        get() = (flashUsed - sections.filter { it.flags.contains("A") && it.address >= FLASH_ORIGIN && it.address < FLASH_ORIGIN + flashTotal }.sumOf { it.size }).coerceAtLeast(0)

    fun format(): String {
        val builder = StringBuilder()
        builder.appendLine("固件大小分析")
        builder.appendLine("  ELF: $elfPath")
        builder.appendLine("  SHA-256: $elfSha256")
        builder.appendLine("  文件大小: $elfBytesOnDisk B（仅记录，不作为 Flash 口径）")
        builtAtMillis?.let { builder.appendLine("  构建时间: ${java.time.Instant.ofEpochMilli(it)}") }
        builder.appendLine()
        builder.appendLine("Flash  ${flashUsed} / ${flashTotal} B  (${"%.1f".format(flashPercent)}%)")
        builder.appendLine("RAM    ${ramStatic} B 静态 + ${stackReservation} B 栈 = ${ramStatic + stackReservation} / ${ramTotal} B  (${"%.1f".format(ramPercent)}%)")
        builder.appendLine("  口径: text=${textBytes} B, data=${dataBytes} B, bss=${bssBytes} B（bss 已扣除栈预留）")
        builder.appendLine()
        builder.appendLine("主要段:")
        sections.filter { it.flags.contains("A") }.sortedByDescending { it.size }.take(12).forEach {
            builder.appendLine("  ${it.name}  ${it.size} B  @0x${it.address.toString(16)}")
        }
        builder.appendLine()
        builder.appendLine("Top 符号（name / size / section）:")
        topSymbols.forEach {
            builder.appendLine("  ${it.name}  ${it.size} B  ${it.region}")
        }
        builder.appendLine()
        notes.forEach { builder.appendLine("  · $it") }
        return builder.toString()
    }

    companion object {
        const val FLASH_ORIGIN = 0x08000000L
        const val FLASH_BYTES = 256L * 1024
    }
}
