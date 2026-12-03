package io.github.gd32assistant

import io.github.gd32assistant.serial.HexFormat
import io.github.gd32assistant.serial.IncrementalTextDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

/** V2-S01: incremental UTF-8 and hex display. */
class SerialCodecTest {

    @Test
    fun `utf8 character split across chunks is decoded once`() {
        val decoder = IncrementalTextDecoder()
        val bytes = "中文".toByteArray(StandardCharsets.UTF_8)
        assertEquals("", decoder.decode(bytes, 1)) // e4
        assertEquals("", decoder.decode(bytes.copyOfRange(1, 2), 1)) // b8
        assertEquals("中", decoder.decode(bytes.copyOfRange(2, 3), 1)) // ad completes 中
        assertEquals("", decoder.decode(bytes.copyOfRange(3, 4), 1)) // e6
        assertEquals("", decoder.decode(bytes.copyOfRange(4, 5), 1)) // 96
        assertEquals("文", decoder.decode(bytes.copyOfRange(5, 6), 1)) // 87 completes 文
    }

    @Test
    fun `invalid bytes are replaced not dropped`() {
        val decoder = IncrementalTextDecoder()
        val text = decoder.decode(byteArrayOf(0x61, 0xff.toByte(), 0x62))
        assertTrue(text.startsWith("a"))
        assertTrue(text.endsWith("b"))
        assertTrue(text.contains('\uFFFD'))
    }

    @Test
    fun `hex format is uppercase byte pairs`() {
        assertEquals("41 0A FF ", HexFormat.format(byteArrayOf(0x41, 0x0a, 0xff.toByte())))
    }
}
