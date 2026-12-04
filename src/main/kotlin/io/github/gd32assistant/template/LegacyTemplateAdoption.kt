package io.github.gd32assistant.template

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** Adoption is limited to the original CCT6 template; a catalog sort order is never chip detection. */
object LegacyTemplateAdoption {
    fun recognizes(projectRoot: Path): Boolean {
        val source = ResourceTemplateSource("gd32f303cc-v1")
        return listOf("ld/gd32f303cct6.ld", "startup/startup_gd32f30x_hd.S", "openocd/gd32f303cc.cfg").all { file ->
            val path = projectRoot.resolve(file)
            Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && runCatching {
                Files.readAllBytes(path).contentEquals(source.read(file))
            }.getOrDefault(false)
        }
    }
}
