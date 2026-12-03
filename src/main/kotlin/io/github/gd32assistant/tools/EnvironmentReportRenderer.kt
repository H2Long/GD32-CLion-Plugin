package io.github.gd32assistant.tools

/** Renders an [EnvironmentReport] as plain text for dialogs, consoles and logs. */
object EnvironmentReportRenderer {

    fun render(report: EnvironmentReport): String {
        val builder = StringBuilder()
        for (check in report.checks) {
            builder.append("[").append(statusLabel(check.status)).append("] ")
            builder.append(check.label)
            if (check.path.isNotEmpty()) builder.append(" — ").append(check.path)
            if (check.version.isNotEmpty()) builder.append(" — ").append(check.version)
            builder.append('\n')
            if (check.detail.isNotEmpty()) builder.append("    ").append(check.detail).append('\n')
            if (check.advice.isNotEmpty()) builder.append("    建议：").append(check.advice).append('\n')
        }
        builder.append('\n').append(report.summary).append('\n')
        return builder.toString()
    }

    fun statusLabel(status: CheckStatus): String = when (status) {
        CheckStatus.PASS -> "通过"
        CheckStatus.WARNING -> "警告"
        CheckStatus.MISSING -> "缺失"
        CheckStatus.INCOMPATIBLE -> "不兼容"
        CheckStatus.SKIPPED -> "跳过"
        else -> "未知"
    }
}
