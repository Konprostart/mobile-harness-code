package com.mobileharness.code.vps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpsInventoryCommandsTest {
    @Test
    fun parsesCompleteSample() {
        val raw = """
            some unrelated shell noise
            MHC_HOSTNAME=hetzner-1
            MHC_OS_NAME=Ubuntu
            MHC_OS_VERSION=20.04.6 LTS
            MHC_KERNEL=5.4.0-169-generic
            MHC_ARCH=x86_64
            MHC_CPU_MODEL=AMD EPYC
            MHC_CPU_CORES=4
            MHC_TOTAL_RAM_MB=8192
            MHC_FREE_RAM_MB=4096
            MHC_TOTAL_DISK_MB=40960
            MHC_FREE_DISK_MB=30720
            MHC_LOAD_AVG=0.05 0.10 0.15
            MHC_PKG_MANAGER=apt
            MHC_PACKAGE_COUNT=812
            MHC_DOCKER_INSTALLED=1
            MHC_DOCKER_VERSION=24.0.7
            MHC_DOCKER_COMPOSE=v2.23.0
            MHC_DOCKER_CONTAINERS=3
            MHC_DOCKER_RUNNING=2
            MHC_DOCKER_IMAGES=5
            MHC_DOCKER_VOLUMES=2
            MHC_DOCKER_NETWORKS=3
            MHC_SERVICE=nginx.service
            MHC_SERVICE=docker.service
            MHC_PORT=tcp 22
            MHC_PORT=tcp 80
            MHC_SEC=fail2ban:active
            MHC_END
        """.trimIndent()
        val inv = VpsInventoryCommands.parseInventory(raw, collectedAtMillis = 99L)
        assertEquals("hetzner-1", inv.system.hostname)
        assertEquals("Ubuntu", inv.system.osName)
        assertEquals(4, inv.system.cpuCores)
        assertEquals(8192L, inv.system.totalRamMb)
        assertEquals(30720L, inv.system.freeDiskMb)
        assertEquals("apt", inv.system.packageManager)
        assertEquals(812, inv.packageCount)
        assertTrue(inv.docker.installed)
        assertEquals("24.0.7", inv.docker.engineVersion)
        assertEquals(3, inv.docker.containerCount)
        assertEquals(2, inv.docker.runningCount)
        assertEquals(listOf("nginx.service", "docker.service"), inv.services)
        assertEquals(listOf("tcp 22", "tcp 80"), inv.listeningPorts)
        assertEquals(listOf("fail2ban:active"), inv.securityFindings)
        assertEquals(99L, inv.collectedAtMillis)
    }

    @Test
    fun parsesMinimalSampleWithDockerAbsent() {
        val raw = """
            MHC_HOSTNAME=h
            MHC_DOCKER_INSTALLED=0
            MHC_END
        """.trimIndent()
        val inv = VpsInventoryCommands.parseInventory(raw)
        assertEquals("h", inv.system.hostname)
        assertFalse(inv.docker.installed)
        assertEquals(0, inv.docker.containerCount)
        assertTrue(inv.services.isEmpty())
    }

    @Test
    fun ignoresNonMhcLinesAndHandlesEmpty() {
        assertTrue(VpsInventoryCommands.parseInventory("").services.isEmpty())
        assertEquals("x", VpsInventoryCommands.parseInventory("MHC_HOSTNAME=x\nother").system.hostname)
    }

    @Test
    fun buildCommandIsNonEmptyAndMentionsKeyProbes() {
        val cmd = VpsInventoryCommands.buildInventoryCommand()
        assertTrue(cmd.isNotBlank())
        assertTrue(cmd.contains("MHC_HOSTNAME"))
        assertTrue(cmd.contains("MHC_DOCKER_INSTALLED"))
        assertTrue(cmd.contains("MHC_END"))
    }
}
