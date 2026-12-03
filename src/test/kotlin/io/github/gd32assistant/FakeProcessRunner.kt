package io.github.gd32assistant

import io.github.gd32assistant.domain.CommandResult
import io.github.gd32assistant.domain.CommandSpec
import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.execution.ProcessRunner
import java.nio.file.Path

/** Records every command and returns scripted results; never starts a process. */
class FakeProcessRunner : ProcessRunner {

    val calls = mutableListOf<CommandSpec>()

    var handler: (CommandSpec) -> CommandResult = { spec -> success(spec) }

    override fun run(
        spec: CommandSpec,
        logFile: Path?,
        onOutput: ((String) -> Unit)?,
        isCancelled: () -> Boolean,
    ): CommandResult {
        calls += spec
        val result = handler(spec)
        onOutput?.invoke(result.boundedTail)
        return result
    }

    fun success(spec: CommandSpec): CommandResult = result(spec, Outcome.SUCCESS, 0)

    fun failure(spec: CommandSpec, exitCode: Int = 1): CommandResult = result(spec, Outcome.FAILED, exitCode)

    fun cancelled(spec: CommandSpec): CommandResult = result(spec, Outcome.CANCELLED, null)

    fun timedOut(spec: CommandSpec): CommandResult = result(spec, Outcome.TIMED_OUT, null)

    private fun result(spec: CommandSpec, outcome: Outcome, exitCode: Int?) = CommandResult(
        spec = spec,
        exitCode = exitCode,
        outcome = outcome,
        startedAtMillis = System.currentTimeMillis(),
        durationMillis = 1,
        logPath = "",
        boundedTail = "",
    )
}
