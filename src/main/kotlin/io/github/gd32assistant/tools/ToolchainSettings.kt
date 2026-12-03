package io.github.gd32assistant.tools

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/**
 * Global, machine-specific tool paths. Stored in the IDE configuration directory, never in a
 * project or in the public device database. Values are only persisted on Apply.
 */
@State(name = "Gd32AssistantToolchain", storages = [Storage("gd32-assistant.xml")])
class ToolchainSettings : PersistentStateComponent<ToolchainSettings.State> {

    class State {
        var cmakeExecutable: String = ""
        var ctestExecutable: String = ""
        var ninjaExecutable: String = ""
        var pythonExecutable: String = ""
        var armGccRoot: String = ""
        var armGdbExecutable: String = ""
        var openocdExecutable: String = ""
        var openocdScripts: String = ""
    }

    private var state = State()

    companion object {
        fun getInstance(): ToolchainSettings =
            com.intellij.openapi.application.ApplicationManager.getApplication().getService(ToolchainSettings::class.java)
    }

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
    }

    /** Applies a snapshot to the persistent state (called from the settings page on Apply). */
    fun update(snapshot: ToolchainSnapshot) {
        state = State().also {
            it.cmakeExecutable = snapshot.cmakeExecutable
            it.ctestExecutable = snapshot.ctestExecutable
            it.ninjaExecutable = snapshot.ninjaExecutable
            it.pythonExecutable = snapshot.pythonExecutable
            it.armGccRoot = snapshot.armGccRoot
            it.armGdbExecutable = snapshot.armGdbExecutable
            it.openocdExecutable = snapshot.openocdExecutable
            it.openocdScripts = snapshot.openocdScripts
        }
    }

    /** Immutable copy used by background tasks so a mid-task Apply cannot swap executables. */
    fun snapshot(): ToolchainSnapshot = ToolchainSnapshot(
        cmakeExecutable = state.cmakeExecutable.trim(),
        ctestExecutable = state.ctestExecutable.trim(),
        ninjaExecutable = state.ninjaExecutable.trim(),
        pythonExecutable = state.pythonExecutable.trim(),
        armGccRoot = state.armGccRoot.trim(),
        armGdbExecutable = state.armGdbExecutable.trim(),
        openocdExecutable = state.openocdExecutable.trim(),
        openocdScripts = state.openocdScripts.trim(),
    )
}
