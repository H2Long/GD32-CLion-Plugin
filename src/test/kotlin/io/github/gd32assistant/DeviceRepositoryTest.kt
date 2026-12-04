package io.github.gd32assistant

import io.github.gd32assistant.domain.ClockId
import io.github.gd32assistant.domain.DeviceRepository
import io.github.gd32assistant.domain.ProbeId
import io.github.gd32assistant.domain.ValidationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DeviceRepositoryTest {

    private fun bundledJson(): String =
        DeviceRepository::class.java.getResourceAsStream(DeviceRepository.RESOURCE_PATH)!!
            .use { it.readBytes().toString(Charsets.UTF_8) }

    @Test
    fun `bundled device matches the contract facts`() {
        val device = DeviceRepository.fromResources().require("gd32f303cct6")

        assertEquals("GD32F303CCT6", device.displayName)
        assertEquals("GD32F30x", device.family)
        assertEquals("LQFP48", device.packageName)
        assertEquals("cortex-m4", device.core)
        assertEquals("fpv4-sp-d16", device.fpu)
        assertEquals("hard", device.floatAbi)
        assertEquals(
            listOf("-mcpu=cortex-m4", "-mthumb", "-mfpu=fpv4-sp-d16", "-mfloat-abi=hard"),
            device.cpuFlags,
        )
        assertEquals(0x08000000L, device.flashOrigin)
        assertEquals(262144L, device.flashBytes)
        assertEquals(0x08040000L, device.flashEndExclusive)
        assertEquals(0x20000000L, device.ramOrigin)
        assertEquals(49152L, device.ramBytes)
        assertEquals(0x2000C000L, device.ramEndExclusive)
        assertEquals(0x2000C000L, device.initialStackPointer)
        assertEquals(2048L, device.stackBytes)
        assertEquals(76, device.vectorWords)
        assertEquals(304L, device.vectorBytes)
        assertEquals("GD32F30X_HD", device.vendorDefine)
        assertEquals("gd32f303cc-v1", device.templateId)
        assertEquals(listOf(ClockId.IRC8M, ClockId.IRC8M_PLL120M, ClockId.HXTAL_8M_PLL120M), device.supportedClocks)
        assertEquals(ClockId.IRC8M, device.defaultClock)
        assertEquals(listOf(ProbeId.STLINK, ProbeId.CMSIS_DAP), device.supportedProbes)
        assertEquals(ProbeId.STLINK, device.defaultProbe)
        assertEquals("target/stm32f1x.cfg", device.openocd.targetScript)
        assertEquals("0x2ba01477", device.openocd.swdDpId)
        assertEquals(16384L, device.openocd.workAreaBytes)
        assertEquals(1000, device.openocd.adapterSpeedKHz)
        assertFalse(device.openocd.hardwareVerified)
        assertEquals(3, device.provenance.size)
        assertTrue(device.provenance.any { it.url.contains("gigadevice.com") })
    }

    @Test
    fun `catalog contains six explicit F303 models and correct capacities`() {
        val devices = DeviceRepository.fromResources()
        assertEquals(6, devices.all().size)
        for ((id, flash, ram) in listOf(
            Triple("gd32f303cbt6", 128L, 32L), Triple("gd32f303cct6", 256L, 48L),
            Triple("gd32f303rct6", 256L, 48L), Triple("gd32f303ret6", 512L, 64L),
            Triple("gd32f303vct6", 256L, 48L), Triple("gd32f303vet6", 512L, 64L),
        )) {
            val device = devices.require(id)
            assertEquals(flash * 1024, device.flashBytes)
            assertEquals(ram * 1024, device.ramBytes)
            assertEquals(device.flashBytes, device.openocd.flashSizeBytes)
            assertFalse(device.openocd.hardwareVerified)
        }
    }

    @Test
    fun `unknown chip is rejected instead of falling back`() {
        val repository = DeviceRepository.fromResources()
        try {
            repository.require("gd32f103c8t6")
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertTrue(e.issues.single().message.contains("gd32f103c8t6"))
        }
        assertEquals(null, repository.get("gd32f103c8t6"))
    }

    @Test
    fun `unknown schema version is rejected with the field name`() {
        val json = bundledJson().replace("\"schemaVersion\": 1", "\"schemaVersion\": 2")
        try {
            DeviceRepository.parseDevice(json)
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertEquals("schemaVersion", e.issues.single().field)
        }
    }

    @Test
    fun `invalid capacities are rejected with the exact field`() {
        val zeroFlash = bundledJson().replace("\"flashBytes\": 262144", "\"flashBytes\": 0")
        try {
            DeviceRepository.parseDevice(zeroFlash)
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertEquals("flashBytes", e.issues.single().field)
        }
    }

    @Test
    fun `openocd flash size must match the declared flash size`() {
        val json = bundledJson().replace("\"flashSizeBytes\": 262144", "\"flashSizeBytes\": 131072")
        try {
            DeviceRepository.parseDevice(json)
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertEquals("openocdMetadata.flashSizeBytes", e.issues.single().field)
        }
    }

    @Test
    fun `unaligned stack budget is rejected`() {
        val json = bundledJson().replace("\"stackBytes\": 2048", "\"stackBytes\": 2001")
        try {
            DeviceRepository.parseDevice(json)
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertEquals("stackBytes", e.issues.single().field)
        }
    }

    @Test
    fun `unknown default clock is rejected`() {
        val json = bundledJson().replace("\"defaultClock\": \"IRC8M\"", "\"defaultClock\": \"IRC48M\"")
        try {
            DeviceRepository.parseDevice(json)
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertEquals("defaultClock", e.issues.single().field)
        }
    }

    @Test
    fun `missing provenance is rejected`() {
        val root = com.google.gson.JsonParser.parseString(bundledJson()).asJsonObject
        root.remove("provenance")
        try {
            DeviceRepository.parseDevice(root.toString())
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertEquals("provenance", e.issues.single().field)
        }
    }

    @Test
    fun `broken json is rejected`() {
        try {
            DeviceRepository.parseDevice("{ not json")
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertNotNull(e.issues.single().message)
        }
    }
}
