package io.github.gd32assistant.state

import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.domain.TaskReport
import io.github.gd32assistant.serial.SerialSettings

/**
 * V2-S03/S04: Flash+Monitor is one pipeline. Monitor opens only after a successful flash. If the
 * flash succeeded but the port cannot open, the flash result is preserved and the monitor failure is
 * reported as a warning (partial success), never as a full green success.
 */
object FlashMonitorOutcome {

    fun combine(
        report: TaskReport,
        settings: SerialSettings,
        open: (SerialSettings) -> String?,
    ): TaskReport {
        if (report.finalOutcome != Outcome.SUCCESS) return report
        if (!settings.valid) {
            return report.copy(warnings = report.warnings + "烧录成功；未配置监视串口，因此没有打开监视器。请在设置页选择串口。")
        }
        val error = try {
            open(settings)
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
        return if (error == null) {
            report
        } else {
            report.copy(warnings = report.warnings + "烧录成功；监视启动失败：$error")
        }
    }
}
