package io.github.gd32assistant

import io.github.gd32assistant.serial.JSerialCommTransport
import io.github.gd32assistant.serial.SerialSettings
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException

/** Verifies the native jSerialComm library loads and error paths are classified without hardware. */
class JSerialCommTransportTest {

    @Test
    fun `native library loads and enumeration does not throw`() {
        assumeTrue(System.getProperty("os.name").lowercase().contains("linux"))
        val ports = JSerialCommTransport().enumerate()
        assertTrue(ports.none { it.path.isBlank() })
    }

    @Test
    fun `opening a missing device fails with a user facing message`() {
        assumeTrue(System.getProperty("os.name").lowercase().contains("linux"))
        val error = runCatching {
            JSerialCommTransport().open(SerialSettings(port = "/dev/gd32-does-not-exist"))
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertTrue(error!!.message!!.contains("无法打开串口"))
    }
}
