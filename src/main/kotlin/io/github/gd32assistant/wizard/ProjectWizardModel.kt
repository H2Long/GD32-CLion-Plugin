package io.github.gd32assistant.wizard

import io.github.gd32assistant.domain.DeviceDefinition
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.ProjectConfig
import io.github.gd32assistant.tools.ToolchainSnapshot
import java.nio.file.Path
import java.util.Locale

/** UI-independent policy shared by both new-project entry points. */
object ProjectWizardModel {
    const val RECENT_LIMIT = 5

    fun search(devices: List<DeviceDefinition>, query: String): List<DeviceDefinition> {
        val terms = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        return devices.filter { device ->
            val text = "${device.displayName} ${device.packageName} ${device.flashBytes / 1024} ${device.ramBytes / 1024}".lowercase(Locale.ROOT)
            terms.all { it in text }
        }
    }

    fun recent(ids: List<String>, devices: DeviceRepository): List<String> =
        ids.filter { devices.get(it) != null }.distinct().take(RECENT_LIMIT)

    fun remember(ids: List<String>, id: String, devices: DeviceRepository): List<String> =
        if (devices.get(id) == null) recent(ids, devices) else recent(listOf(id) + ids, devices)

    fun target(parent: String, name: String): String = when {
        parent.isBlank() -> "请选择目标父目录"
        name.isBlank() -> "请输入工程名"
        else -> runCatching { Path.of(parent.trim()).resolve(name.trim()).toAbsolutePath().normalize().toString() }
            .getOrDefault("目录包含无效字符")
    }

    fun missingTools(tools: ToolchainSnapshot): List<String> = buildList {
        if (!tools.hasCmake) add("CMake")
        if (!tools.hasNinja) add("Ninja")
        if (!tools.hasPython) add("Python 3")
        if (!tools.hasArmGcc) add("Arm GCC")
        if (!tools.hasOpenOcd) add("OpenOCD（烧录/调试）")
    }

    fun summary(config: ProjectConfig, target: String, devices: DeviceRepository): String {
        val device = devices.require(config.deviceId)
        val crystal = if (config.clockId.requiresExternalCrystal) "需要板载 8 MHz 外部晶振" else "无需外部晶振"
        return "目录：$target\n芯片：${device.displayName} · ${device.packageName}\n" +
            "时钟：${config.clockId.displayName}；$crystal\n探针：${config.probeId.displayName}"
    }
}
