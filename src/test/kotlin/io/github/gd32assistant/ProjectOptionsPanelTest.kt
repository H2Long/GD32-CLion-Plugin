package io.github.gd32assistant

import io.github.gd32assistant.domain.*
import io.github.gd32assistant.tools.ToolchainSnapshot
import io.github.gd32assistant.wizard.ProjectOptionsPanel
import org.junit.Assert.*
import org.junit.Test
import javax.swing.SwingUtilities

class ProjectOptionsPanelTest {
    @Test fun `search recent summary fold and settings action share the live selection`() {
        SwingUtilities.invokeAndWait {
            var tools = ToolchainSnapshot()
            var opened = 0
            val panel = ProjectOptionsPanel(DeviceRepository.fromResources(), listOf("gd32f303ret6"),
                { tools }, { opened++; tools = Fixtures.tools() })
            assertFalse(panel.advancedPanel.isVisible)
            panel.advancedToggle.doClick()
            assertTrue(panel.advancedPanel.isVisible)
            panel.searchField.text = "not-supported"
            assertNull(panel.config())
            panel.recentCombo.selectedItem = "gd32f303ret6"
            assertEquals("", panel.searchField.text)
            assertEquals("gd32f303ret6", panel.config()!!.deviceId)
            panel.clockCombo.selectedItem = ClockId.HXTAL_8M_PLL120M
            panel.probeCombo.selectedItem = ProbeId.CMSIS_DAP
            panel.setTarget("/tmp/new project")
            assertTrue(panel.summaryArea.text.contains("/tmp/new project"))
            assertTrue(panel.summaryArea.text.contains("GD32F303RET6"))
            assertTrue(panel.summaryArea.text.contains("8 MHz 外部晶振"))
            assertTrue(panel.summaryArea.text.contains("CMSIS-DAP"))
            assertTrue(panel.toolStatus.text.contains("尚未配置"))
            panel.settingsButton.doClick()
            assertEquals(1, opened)
            assertTrue(panel.toolStatus.text.contains("工具路径已配置"))
            var changed = 0
            panel.onChanged = { changed++ }
            panel.setTarget("/tmp/new project")
            assertEquals(0, changed) // Native validate/location callback must not recurse.
            panel.advancedToggle.doClick()
            for (width in listOf(480, 580, 800)) {
                val root = javax.swing.JPanel(java.awt.BorderLayout()).apply {
                    border = javax.swing.BorderFactory.createEmptyBorder(16, 16, 16, 16)
                    add(panel, java.awt.BorderLayout.NORTH)
                    setSize(width, 980)
                }
                fun layout(component: java.awt.Container) {
                    component.doLayout()
                    component.components.filterIsInstance<java.awt.Container>().forEach { layout(it) }
                }
                layout(root)
                val image = java.awt.image.BufferedImage(width, 980, java.awt.image.BufferedImage.TYPE_INT_RGB)
                val graphics = image.createGraphics()
                root.paint(graphics)
                graphics.dispose()
                javax.imageio.ImageIO.write(image, "png", java.io.File("/tmp/gd32-wizard-options-$width.png"))
                assertTrue("summary width", panel.summaryArea.width > 0)
                assertTrue("summary visible within panel", panel.summaryArea.y + panel.summaryArea.height <= panel.height)
            }
        }
    }
}
