package io.github.gd32assistant.serial

/** Serial monitor parameters. They never enter the shareable project marker. */
data class SerialSettings(
    val port: String = "",
    val baud: Int = 115200,
    val dataBits: Int = 8,
    val stopBits: Int = 1,
    val parity: Int = 0,
    val flowControl: Int = 0,
) {
    val valid: Boolean get() = port.isNotBlank() && baud in 50..4_000_000
}

enum class SerialState { CLOSED, OPENING, OPEN, ERROR }

data class SerialSnapshot(
    val state: SerialState = SerialState.CLOSED,
    val settings: SerialSettings = SerialSettings(),
    val error: String? = null,
    val bytesRead: Long = 0,
    val bytesWritten: Long = 0,
    val droppedChunks: Long = 0,
    val sessionLogPath: String? = null,
) {
    val open: Boolean get() = state == SerialState.OPEN
}

enum class LineEnding(val label: String, val bytes: ByteArray) {
    NONE("None", byteArrayOf()),
    LF("LF", byteArrayOf('\n'.code.toByte())),
    CRLF("CRLF", byteArrayOf('\r'.code.toByte(), '\n'.code.toByte())),
}

data class SerialChunk(
    val text: String,
    val timestampMillis: Long,
    val hex: Boolean,
    val raw: ByteArray? = null,
)
