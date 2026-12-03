package io.github.gd32assistant.serial

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Incremental UTF-8 decoder: a multi-byte character split across two reads is carried into the
 * next decode instead of becoming U+FFFD. Invalid bytes are replaced, never dropped silently.
 */
class IncrementalTextDecoder(
    private val charset: Charset = StandardCharsets.UTF_8,
) {
    private val decoder = charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var pending = ByteArray(0)

    fun decode(bytes: ByteArray, length: Int = bytes.size): String {
        if (length <= 0) return ""
        val all = ByteArray(pending.size + length)
        System.arraycopy(pending, 0, all, 0, pending.size)
        System.arraycopy(bytes, 0, all, pending.size, length)
        val input = ByteBuffer.wrap(all)
        val output = CharBuffer.allocate(all.size + 2)
        decoder.decode(input, output, false)
        pending = ByteArray(input.remaining())
        input.get(pending)
        output.flip()
        return output.toString()
    }

    fun reset() {
        pending = ByteArray(0)
        decoder.reset()
    }
}

object HexFormat {
    fun format(bytes: ByteArray, length: Int = bytes.size): String {
        val builder = StringBuilder(length * 3)
        for (i in 0 until length) {
            val value = bytes[i].toInt() and 0xff
            builder.append(HEX[value ushr 4]).append(HEX[value and 0x0f]).append(' ')
        }
        return builder.toString()
    }

    private const val HEX = "0123456789ABCDEF"
}
