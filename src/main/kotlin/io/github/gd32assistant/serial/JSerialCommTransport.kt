package io.github.gd32assistant.serial

import com.fazecast.jSerialComm.SerialPort
import java.io.IOException

/**
 * jSerialComm backend. DTR/RTS are not toggled by the plugin; the driver may still pulse them
 * when opening, which the UI documents. Timeouts are short so the reader loop can stop quickly.
 */
class JSerialCommTransport : SerialTransport {

    override fun enumerate(): List<SerialPortInfo> = SerialPort.getCommPorts().map {
        SerialPortInfo(it.systemPortPath, it.descriptivePortName)
    }.sortedBy { it.path }

    override fun open(settings: SerialSettings): SerialSession {
        if (!settings.valid) throw IOException("串口参数无效：${settings.port} @ ${settings.baud}")
        val port = try {
            SerialPort.getCommPort(settings.port).also {
                it.setComPortParameters(settings.baud, settings.dataBits, settings.stopBits, settings.parity)
                it.setFlowControl(settings.flowControl)
                it.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 100, 0)
            }
        } catch (e: Throwable) {
            throw IOException(
                "无法打开串口 ${settings.port}：设备不存在、路径无效或参数不受驱动支持（${e.message}）",
                e,
            )
        }
        if (!port.openPort()) {
            throw IOException(
                "无法打开串口 ${settings.port}：设备不存在、权限不足或已被其他程序占用",
            )
        }
        return JSerialCommSession(port, settings.port)
    }

    private class JSerialCommSession(
        private val port: SerialPort,
        override val path: String,
    ) : SerialSession {
        override val isOpen: Boolean get() = port.isOpen

        override fun read(buffer: ByteArray): Int {
            val count = port.readBytes(buffer, buffer.size)
            return if (count < 0) -1 else count
        }

        override fun write(bytes: ByteArray) {
            SerialWrites.writeFully(bytes) { offset, length -> port.writeBytes(bytes, length, offset) }
        }

        override fun close() {
            if (port.isOpen) runCatching { port.closePort() }
        }
    }
}

/** Native drivers may accept only a prefix of a frame, or return -1/0 on failure. */
internal object SerialWrites {
    fun writeFully(bytes: ByteArray, write: (offset: Int, length: Int) -> Int) {
        var offset = 0
        while (offset < bytes.size) {
            val remaining = bytes.size - offset
            val count = write(offset, remaining)
            if (count <= 0 || count > remaining) {
                throw IOException("串口写入失败：已发送 $offset/${bytes.size} 字节（驱动返回 $count）")
            }
            offset += count
        }
    }
}
