package io.github.gd32assistant

import io.github.gd32assistant.domain.*
import io.github.gd32assistant.tools.ToolchainSnapshot
import io.github.gd32assistant.wizard.*
import org.junit.Assert.*
import org.junit.Test

class ProjectWizardModelTest {
    private val devices = DeviceRepository.fromResources()

    @Test fun `search is case insensitive and matches multiple terms without guessing`() {
        assertEquals(listOf("gd32f303ret6"), ProjectWizardModel.search(devices.all(), " f303re ").map { it.id })
        assertEquals(listOf("gd32f303ret6"), ProjectWizardModel.search(devices.all(), "lqfp64 512").map { it.id })
        assertEquals(6, ProjectWizardModel.search(devices.all(), "  ").size)
        assertTrue(ProjectWizardModel.search(devices.all(), "GD32F103").isEmpty())
    }

    @Test fun `history is unique bounded and ignores unavailable devices`() {
        val all = devices.all().map { it.id }
        val history = ProjectWizardModel.remember(listOf("removed-chip") + all + all, all.last(), devices)
        assertEquals(all.last(), history.first())
        assertEquals(5, history.size)
        assertEquals(history.distinct(), history)
        assertFalse(history.contains("removed-chip"))
        assertEquals(history, ProjectWizardModel.remember(history, "unknown", devices))
    }

    @Test fun `summary updates target model crystal and probe`() {
        val config = Fixtures.config(clock = ClockId.HXTAL_8M_PLL120M, probe = ProbeId.CMSIS_DAP).copy(deviceId = "gd32f303ret6")
        val summary = ProjectWizardModel.summary(config, "/tmp/我的 工程", devices)
        assertTrue(summary.contains("/tmp/我的 工程"))
        assertTrue(summary.contains("GD32F303RET6"))
        assertTrue(summary.contains("LQFP64"))
        assertTrue(summary.contains("需要板载 8 MHz 外部晶振"))
        assertTrue(summary.contains("CMSIS-DAP"))
        assertTrue(ProjectWizardModel.summary(Fixtures.config(), "/tmp/demo", devices).contains("无需外部晶振"))
    }

    @Test fun `target preview and missing tools remain actionable`() {
        assertEquals("/tmp/父目录/示例", ProjectWizardModel.target("/tmp/父目录", "示例"))
        assertTrue(ProjectWizardModel.target("", "demo").contains("请选择"))
        assertTrue(ProjectWizardModel.target("/tmp", "").contains("工程名"))
        assertTrue(ProjectWizardModel.target("\u0000", "demo").contains("无效"))
        assertEquals(5, ProjectWizardModel.missingTools(ToolchainSnapshot()).size)
        assertTrue(ProjectWizardModel.missingTools(Fixtures.tools()).isEmpty())
    }

    @Test fun `persistent history loads defensively and uses snapshots`() {
        val store = RecentDeviceSettings()
        store.loadState(RecentDeviceSettings.State().apply { deviceIds = mutableListOf("unknown", "gd32f303ret6", "gd32f303ret6") })
        assertEquals(listOf("gd32f303ret6"), store.ids())
        store.remember("gd32f303cct6")
        store.state.deviceIds.clear()
        assertEquals(listOf("gd32f303cct6", "gd32f303ret6"), store.ids())
        val restored = RecentDeviceSettings()
        restored.loadState(store.state)
        assertEquals(store.ids(), restored.ids())
    }
}
