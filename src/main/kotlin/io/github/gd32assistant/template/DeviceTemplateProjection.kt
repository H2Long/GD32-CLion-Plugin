package io.github.gd32assistant.template

import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.domain.ValidationException
import io.github.gd32assistant.domain.ValidationIssue
import java.nio.file.Files
import java.nio.file.Path

/** Projects verified F303 HD device facts into a NEW staging tree; never edits vendor sources. */
internal object DeviceTemplateProjection {
    fun apply(staging: Path, config: ProjectConfig) {
        val device = DeviceRepository.fromResources().require(config.deviceId)
        if (config.templateId != device.templateId || config.clockId !in device.supportedClocks ||
            config.probeId !in device.supportedProbes) {
            throw ValidationException(listOf(ValidationIssue("deviceId", "芯片、模板、时钟或探针配置不一致")))
        }
        if (device.id == "gd32f303cct6") return
        require(device.family == "GD32F30x" && device.vendorDefine == "GD32F30X_HD" && device.vectorWords == 76)
        fun replace(file: String, old: String, new: String) {
            val path = staging.resolve(file)
            val text = Files.readString(path)
            check(text.contains(old)) { "模板投影锚点缺失：$file / $old" }
            Files.writeString(path, text.replace(old, new))
        }
        val flashKiB = device.flashBytes / 1024
        val ramKiB = device.ramBytes / 1024
        replace("ld/gd32f303cct6.ld", "LENGTH = 256K", "LENGTH = ${flashKiB}K")
        replace("ld/gd32f303cct6.ld", "LENGTH = 48K", "LENGTH = ${ramKiB}K")
        replace("openocd/gd32f303cc.cfg", "set FLASH_SIZE 0x40000", "set FLASH_SIZE 0x${device.flashBytes.toString(16)}")
        replace("openocd/gd32f303cc.cfg", "GD32F303CCT6", device.displayName)
        replace("openocd/gd32f303cc.cfg", "256 KiB Flash, 48 KiB SRAM", "$flashKiB KiB Flash, $ramKiB KiB SRAM")
        replace("scripts/verify_firmware.py", "256 * 1024", "$flashKiB * 1024")
        replace("scripts/verify_firmware.py", "0x08040000", "0x${device.flashEndExclusive.toString(16)}")
        replace("scripts/verify_firmware.py", "0x2000C000", "0x${device.ramEndExclusive.toString(16)}")
        replace("scripts/verify_firmware.py", "256 KiB Flash / 48 KiB SRAM", "$flashKiB KiB Flash / $ramKiB KiB SRAM")
        replace("CMakeLists.txt", "GD32F303CCT6: Cortex-M4F, Flash 256 KiB, SRAM 48 KiB", "${device.displayName}: Cortex-M4F, Flash $flashKiB KiB, SRAM $ramKiB KiB")
        replace("debug/gd32f303cc.gdb", "GD32F303CCT6", device.displayName)
        replace("README.md", "GD32F303CCT6", device.displayName)
        replace("README.md", "256 KiB Flash，48 KiB SRAM，LQFP48", "$flashKiB KiB Flash，$ramKiB KiB SRAM，${device.packageName}")
        Files.writeString(staging.resolve("README.md"), Files.readString(staging.resolve("README.md")) +
            "\n兼容路径：模板、产物文件名和 OpenOCD target 保留 gd32f303cc 前缀；实际型号为 ${device.displayName}，内存布局按该型号生成。PC13 为示例接线，硬件烧录尚未验证。\n")
    }
}
