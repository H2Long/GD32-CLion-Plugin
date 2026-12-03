package io.github.gd32assistant.state

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import io.github.gd32assistant.domain.Profile

/**
 * Machine-local, project-scoped UI settings. These never go into the shareable
 * `.gd32/project.json`: serial devices and local UI choices must not leak into a repository.
 */
@State(name = "Gd32AssistantLocalSettings", storages = [Storage("gd32-local.xml")])
class Gd32LocalSettings : PersistentStateComponent<Gd32LocalSettings.State> {

    class State {
        var profileId: String = Profile.DEBUG.id
        var serialPort: String = ""
        var baudRate: Int = 115200
        var textEncoding: String = "UTF-8"
        var hexDisplay: Boolean = false
        var showTimestamps: Boolean = false
        var monitorFollow: Boolean = true
        var splitLocation: Int = 0
        var lastTaskId: String = ""
    }

    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
    }

    fun profile(): Profile = Profile.fromId(state.profileId) ?: Profile.DEBUG

    fun setProfile(profile: Profile) {
        state.profileId = profile.id
    }

    fun serialPort(): String = state.serialPort

    fun setSerialPort(path: String) {
        state.serialPort = path
    }

    fun baudRate(): Int = state.baudRate

    fun setBaudRate(value: Int) {
        state.baudRate = value
    }
}
