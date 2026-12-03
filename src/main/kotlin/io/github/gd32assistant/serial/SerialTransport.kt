package io.github.gd32assistant.serial

import java.io.Closeable

/** One open serial session. Reads may return 0 on a timeout, or a negative value on EOF. */
interface SerialSession : Closeable {
    val path: String
    val isOpen: Boolean
    fun read(buffer: ByteArray): Int
    fun write(bytes: ByteArray)
}

/**
 * Serial backend abstraction. The production implementation uses jSerialComm (Apache-2.0); tests
 * use a Linux PTY-backed implementation so the session/decoder/UI logic is exercised without
 * depending on a real USB-UART adapter.
 */
interface SerialTransport {
    fun enumerate(): List<SerialPortInfo>
    fun open(settings: SerialSettings): SerialSession
}

data class SerialPortInfo(val path: String, val description: String)
