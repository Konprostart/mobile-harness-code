package com.mobileharness.code.vps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.File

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
    fun buildCommandUsesQuotedHeredocToForcePosixSh() {
        val cmd = VpsInventoryCommands.buildInventoryCommand()
        assertTrue(cmd.isNotBlank())
        assertTrue("expected heredoc opener, got: $cmd", cmd.startsWith("sh <<'MHC_EOF'\n"))
        assertTrue("expected heredoc terminator, got: $cmd", cmd.endsWith("\nMHC_EOF"))
        // The script body is embedded verbatim between the heredoc markers.
        assertTrue(cmd.contains(VpsInventoryCommands.INVENTORY_SCRIPT))
        // The raw script must not itself wrap in another `sh -c` (which caused the breakage).
        assertFalse(VpsInventoryCommands.INVENTORY_SCRIPT.contains("sh -c"))
        // The heredoc delimiter is quoted, so the login shell must not expand ${'$'}/backticks.
        assertTrue(cmd.contains("<<'MHC_EOF'"))
    }

    @Test
    fun buildCommandFitsSanitizeLimit() {
        // SshCommand.sanitize() rejects commands over 4096 chars; the payload must stay under it.
        assertTrue(VpsInventoryCommands.buildInventoryCommand().length <= 4096)
    }

    @Test
    fun scriptMentionsAllKeyProbes() {
        val script = VpsInventoryCommands.INVENTORY_SCRIPT
        assertTrue(script.contains("MHC_HOSTNAME"))
        assertTrue(script.contains("MHC_DOCKER_INSTALLED"))
        assertTrue(script.contains("MHC_SERVICE"))
        assertTrue(script.contains("MHC_PORT"))
        assertTrue(script.contains("MHC_END"))
    }

    @Test
    fun scriptHasBalancedQuotes() {
        val script = VpsInventoryCommands.INVENTORY_SCRIPT
        assertEquals("single quotes must be balanced", 0, script.count { it == '\'' } % 2)
        assertEquals("double quotes must be balanced", 0, script.count { it == '"' } % 2)
    }

    @Test
    fun scriptHasBalancedControlStructures() {
        val script = VpsInventoryCommands.INVENTORY_SCRIPT
        val ifCount = Regex("\\bif\\b").findAll(script).count()
        val fiCount = Regex("\\bfi\\b").findAll(script).count()
        val forCount = Regex("\\bfor\\b").findAll(script).count()
        val doneCount = Regex("\\bdone\\b").findAll(script).count()
        assertTrue("expected at least one if/fi", ifCount > 0)
        assertEquals("if/fi must be balanced", ifCount, fiCount)
        assertEquals("for/done must be balanced", forCount, doneCount)
    }

    @Test
    fun rawScriptIsValidPosixSh() {
        Assume.assumeTrue("POSIX sh unavailable in test env", shAvailable())
        assertShSyntaxValid(VpsInventoryCommands.INVENTORY_SCRIPT)
    }

    @Test
    fun fullCommandIsValidPosixSh() {
        Assume.assumeTrue("POSIX sh unavailable in test env", shAvailable())
        assertShSyntaxValid(VpsInventoryCommands.buildInventoryCommand())
    }

    @Test
    fun fullCommandExecutesAndEmitsMhcEnd() {
        Assume.assumeTrue("POSIX sh unavailable in test env", shAvailable())
        // Run exactly the way sshd does: `login-shell -c "<command>"`. The old `sh -c '...'`
        // wrapper died here with "Unterminated quoted string"; the quoted heredoc must run to
        // completion and emit the machine-readable terminator.
        val process = ProcessBuilder("/bin/sh", "-c", VpsInventoryCommands.buildInventoryCommand())
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val exit = process.waitFor()
        assertEquals("command exited non-zero: $output", 0, exit)
        assertTrue("missing MHC_END terminator in output:\n$output", output.contains("MHC_END"))
        assertTrue("missing MHC_HOSTNAME in output:\n$output", output.contains("MHC_HOSTNAME="))
        assertTrue("missing docker probe in output:\n$output", output.contains("MHC_DOCKER_INSTALLED="))
    }

    // --- helpers ---

    private fun shAvailable(): Boolean = runCatching {
        ProcessBuilder("/bin/sh", "-c", "true").start().waitFor() == 0
    }.getOrDefault(false)

    private fun assertShSyntaxValid(script: String) {
        val file = File.createTempFile("mhc-inventory", ".sh")
        file.writeText(script)
        try {
            val process = ProcessBuilder("/bin/sh", "-n", file.absolutePath)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            assertEquals("sh -n rejected the script: $output", 0, exit)
        } finally {
            file.delete()
        }
    }
}
