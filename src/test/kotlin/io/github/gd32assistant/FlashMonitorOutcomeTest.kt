package io.github.gd32assistant

import io.github.gd32assistant.domain.Outcome
import io.github.gd32assistant.domain.TaskReport
import io.github.gd32assistant.serial.SerialSettings
import io.github.gd32assistant.state.FlashMonitorOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** V2-S03/S04 without hardware: monitor opens only after success; partial results are preserved. */
class FlashMonitorOutcomeTest {

    private val settings = SerialSettings(port = "/dev/pts/test", baud = 115200)

    @Test
    fun `failed or cancelled flash never opens the monitor`() {
        for (outcome in listOf(Outcome.FAILED, Outcome.CANCELLED, Outcome.TIMED_OUT)) {
            val calls = AtomicInteger()
            val report = TaskReport("烧录", emptyList(), outcome, message = "flash $outcome")
            val combined = FlashMonitorOutcome.combine(report, settings) {
                calls.incrementAndGet()
                null
            }
            assertEquals(0, calls.get())
            assertEquals(outcome, combined.finalOutcome)
        }
    }

    @Test
    fun `successful flash opens the monitor`() {
        val calls = AtomicInteger()
        val report = TaskReport("烧录", emptyList(), Outcome.SUCCESS, message = "烧录完成")
        val combined = FlashMonitorOutcome.combine(report, settings) {
            calls.incrementAndGet()
            null
        }
        assertEquals(1, calls.get())
        assertEquals(Outcome.SUCCESS, combined.finalOutcome)
        assertTrue(combined.warnings.isEmpty())
    }

    @Test
    fun `flash success with monitor failure keeps flash result and reports warning`() {
        val report = TaskReport("烧录", emptyList(), Outcome.SUCCESS, message = "烧录完成")
        val combined = FlashMonitorOutcome.combine(report, settings) { "端口被占用" }
        assertEquals(Outcome.SUCCESS, combined.finalOutcome)
        assertEquals("烧录完成", combined.message)
        assertTrue(combined.warnings.single().contains("烧录成功"))
        assertTrue(combined.warnings.single().contains("端口被占用"))
    }

    @Test
    fun `unconfigured monitor is a warning after flash`() {
        val report = TaskReport("烧录", emptyList(), Outcome.SUCCESS, message = "烧录完成")
        val combined = FlashMonitorOutcome.combine(report, SerialSettings()) { error("must not open") }
        assertEquals(Outcome.SUCCESS, combined.finalOutcome)
        assertTrue(combined.warnings.single().contains("未配置监视串口"))
    }

    @Test
    fun `backend exception cannot erase a successful flash result`() {
        val report = TaskReport("烧录", emptyList(), Outcome.SUCCESS, message = "烧录完成")
        val combined = FlashMonitorOutcome.combine(report, settings) { throw java.io.IOException("native failure") }
        assertEquals(Outcome.SUCCESS, combined.finalOutcome)
        assertTrue(combined.warnings.single().contains("native failure"))
    }

    @Test
    fun `monitor warnings preserve existing pipeline warnings`() {
        val report = TaskReport("烧录", emptyList(), Outcome.SUCCESS, warnings = listOf("existing warning"))
        val combined = FlashMonitorOutcome.combine(report, settings) { "port busy" }
        assertEquals(listOf("existing warning", "烧录成功；监视启动失败：port busy"), combined.warnings)
    }
}
