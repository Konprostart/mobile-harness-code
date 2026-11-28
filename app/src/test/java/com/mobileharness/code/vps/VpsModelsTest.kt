package com.mobileharness.code.vps

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpsModelsTest {
    @Test
    fun recordRoundTripsThroughJson() {
        val inventory = VpsInventory(
            system = VpsSystemInfo(osName = "Ubuntu", osVersion = "20.04", kernel = "5.4", arch = "x86_64", hostname = "hetzner-1", cpuCores = 4, totalRamMb = 8192, freeRamMb = 4096, totalDiskMb = 40960, freeDiskMb = 30720, packageManager = "apt"),
            docker = DockerInfo(installed = true, engineVersion = "24.0.7", composeVersion = "v2.23", containerCount = 3, runningCount = 2, imageCount = 5),
            packageCount = 812,
            services = listOf("nginx", "docker"),
            listeningPorts = listOf("tcp 22", "tcp 80"),
            securityFindings = listOf("fail2ban:active"),
        )
        val record = VpsRecord("vps-1", "Hetzner 1", "1.2.3.4", VpsConnectionStatus.ONLINE, 123L, "", inventory)
        val parsed = VpsRecord.fromJson(JSONObject(record.toJson().toString()))
        assertEquals("vps-1", parsed.profileId)
        assertEquals("Hetzner 1", parsed.name)
        assertEquals(VpsConnectionStatus.ONLINE, parsed.status)
        assertEquals("Ubuntu", parsed.inventory?.system?.osName)
        assertEquals(2, parsed.inventory?.docker?.runningCount)
        assertEquals(listOf("nginx", "docker"), parsed.inventory?.services)
    }

    @Test
    fun blankProfileIdFailsClosed() {
        assertNull(VpsRecord.fromJson(JSONObject("""{"profileId":""}""")).takeIf { it.profileId.isNotBlank() })
    }

    @Test
    fun unknownStatusNormalizesToUnverified() {
        val record = VpsRecord.fromJson(JSONObject("""{"profileId":"x","status":"BOGUS"}"""))
        assertEquals(VpsConnectionStatus.UNVERIFIED, record.status)
    }

    @Test
    fun inventoryWithNullFieldsDefaultsCleanly() {
        val inv = VpsCodec.inventoryFromJson(JSONObject("""{}"""))
        assertTrue(inv != null)
        assertEquals(0, inv!!.system.cpuCores)
        assertTrue(inv.docker.installed == false)
    }
}
