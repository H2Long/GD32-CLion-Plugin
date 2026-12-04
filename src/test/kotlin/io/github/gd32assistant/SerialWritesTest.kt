package io.github.gd32assistant

import io.github.gd32assistant.serial.SerialWrites
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

class SerialWritesTest {
    @Test
    fun `short writes preserve the complete frame without duplicated bytes`() {
        val frame = "中文 serial\r\n".toByteArray()
        val output = ByteArrayOutputStream()
        SerialWrites.writeFully(frame) { offset, length ->
            val count = minOf(2, length)
            output.write(frame, offset, count)
            count
        }
        assertArrayEquals(frame, output.toByteArray())
    }

    @Test
    fun `zero or negative native result is a send failure`() {
        for (code in listOf(0, -1)) {
            val error = runCatching { SerialWrites.writeFully(byteArrayOf(1)) { _, _ -> code } }.exceptionOrNull()
            assertTrue(error is IOException)
            assertTrue(error!!.message!!.contains("0/1"))
        }
    }

    @Test
    fun `partial failure reports progress instead of pretending success`() {
        var calls = 0
        val error = runCatching {
            SerialWrites.writeFully(byteArrayOf(1, 2, 3)) { _, _ -> if (calls++ == 0) 2 else -1 }
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertTrue(error!!.message!!.contains("2/3"))
    }

    @Test
    fun `empty frame never calls native write`() {
        SerialWrites.writeFully(byteArrayOf()) { _, _ -> error("unexpected write") }
    }
}
