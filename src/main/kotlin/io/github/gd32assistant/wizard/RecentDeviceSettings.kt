package io.github.gd32assistant.wizard

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import io.github.gd32assistant.domain.DeviceRepository

/** Records successful creation only; cancelled dialogs never alter history. */
@State(name = "Gd32AssistantRecentDevices", storages = [Storage("gd32-assistant-wizard.xml")])
class RecentDeviceSettings : PersistentStateComponent<RecentDeviceSettings.State> {
    class State { var deviceIds: MutableList<String> = mutableListOf() }
    private var data = State()
    @Synchronized override fun getState(): State = State().also { it.deviceIds = data.deviceIds.toMutableList() }
    @Synchronized override fun loadState(state: State) {
        data = State().also { it.deviceIds = ProjectWizardModel.recent(state.deviceIds, DeviceRepository.fromResources()).toMutableList() }
    }
    @Synchronized fun ids(): List<String> = data.deviceIds.toList()
    @Synchronized fun remember(id: String) {
        data.deviceIds = ProjectWizardModel.remember(data.deviceIds, id, DeviceRepository.fromResources()).toMutableList()
    }
    companion object {
        fun getInstance(): RecentDeviceSettings = com.intellij.openapi.application.ApplicationManager.getApplication()
            .getService(RecentDeviceSettings::class.java)
    }
}
