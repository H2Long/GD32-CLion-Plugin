package io.github.gd32assistant.serial

import java.nio.file.Files
import java.nio.file.Path

/** Enumerates common Linux serial device nodes; the settings field stays editable for others. */
object SerialPorts {

    fun list(): List<String> {
        val dev = Path.of("/dev")
        if (!Files.isDirectory(dev)) return emptyList()
        return runCatching {
            Files.newDirectoryStream(dev).use { stream ->
                stream.map { it.fileName.toString() }
                    .filter { it.startsWith("ttyUSB") || it.startsWith("ttyACM") || it.startsWith("ttyS") }
                    .filter { Files.isReadable(dev.resolve(it)) }
                    .sorted()
                    .toList()
            }
        }.getOrDefault(emptyList())
    }
}
