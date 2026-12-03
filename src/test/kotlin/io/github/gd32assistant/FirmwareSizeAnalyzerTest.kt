package io.github.gd32assistant

import io.github.gd32assistant.analysis.FirmwareSizeAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** V2-U10/I04: size accounting from real tool output, stack counted once, no ELF-file-size shortcut. */
class FirmwareSizeAnalyzerTest {

    private val analyzer = FirmwareSizeAnalyzer()

    private val readelf = """
        Section Headers:
          [Nr] Name              Type            Addr     Off    Size   ES Flg Lk Inf Al
          [ 0]                   NULL            00000000 000000 000000 00      0   0  0
          [ 1] .isr_vector       PROGBITS        08000000 001000 000130 00   A  0   0 512
          [ 2] .text             PROGBITS        08000130 001130 000418 00  AX  0   0  4
          [ 3] .rodata           PROGBITS        08000548 001548 000030 00   A  0   0  4
          [ 4] .data             PROGBITS        20000000 002000 000008 00  WA  0   0  4
          [ 5] .bss              NOBITS          20000008 002008 000008 00  WA  0   0  4
          [ 6] .noinit           NOBITS          20000010 000000 000000 00  WA  0   0  1
          [ 7] .stack_reservation NOBITS          20000010 002010 000800 00  WA  0   0  1
    """.trimIndent()

    private val size = """
        section                size        addr
        .isr_vector             304   134217728
        .text                  1048   134218032
        .rodata                  48   134219080
        .data                     8   536870912
        .bss                      8   536870920
        .stack_reservation     2048   536870928
        .debug_info           10384           0
    """.trimIndent()

    private val nm = """
        08000260 00000002 W Default_Handler
        08000260 00000002 T Reset_Handler
        08000130 00000400 T main
        20000000 00000008 D g_systick
    """.trimIndent()

    @Test
    fun `flash includes data and ram excludes stack reservation`() {
        val elf = Files.createTempFile("size-fixture", ".elf")
        Files.write(elf, byteArrayOf(0x7f, 0x45, 0x4c, 0x46))
        val result = analyzer.buildReport(elf, size, readelf, nm)
        val report = result.report ?: error(result.error ?: "unknown")
        // size -A: text = 304+1048+48 = 1400, data = 8, bss = 8+2048 = 2056
        assertEquals(1400L + 8L, report.flashUsed)
        assertEquals(8L + 8L, report.ramStatic)
        assertEquals(2048L, report.stackReservation)
        assertEquals(16L + 2048L, report.ramStatic + report.stackReservation)
        assertEquals(2056L, report.bssBytes)
        assertTrue(report.flashUsed < report.elfBytesOnDisk.coerceAtLeast(0) + 1_000_000)
        assertTrue(report.topSymbols.any { it.name == "main" && it.size == 1024L })
        assertTrue(report.format().contains("Flash"))
        Files.deleteIfExists(elf)
    }

    @Test
    fun `default size output is accepted too`() {
        val text = """
               text    data     bss     dec     hex filename
               1400       8    2056    3464     d88 gd32f303cc.elf
        """.trimIndent()
        val summary = analyzer.parseSize(text, "gd32f303cc.elf")!!
        assertEquals(1400L, summary.text)
        assertEquals(8L, summary.data)
        assertEquals(2056L, summary.bss)
    }

    @Test
    fun `sections and symbols are parsed`() {
        val sections = analyzer.parseSections(readelf)
        assertEquals(".stack_reservation", sections.first { it.size == 2048L }.name)
        val symbols = analyzer.parseSymbols(nm, sections)
        assertEquals("main", symbols.first().name)
        assertEquals(1024L, symbols.first().size)
    }

    @Test
    fun `missing elf is reported without running a tool`() {
        val result = analyzer.analyze(Files.createTempDirectory("no-elf").resolve("x.elf"), Fixtures.tools())
        assertTrue(result.error!!.contains("不存在"))
    }
}
