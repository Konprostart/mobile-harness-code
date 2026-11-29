package com.mobileharness.code.vps

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSystemCommandsTest {

    private fun args(vararg pairs: Pair<String, Any>): JSONObject =
        JSONObject().apply { pairs.forEach { (k, v) -> put(k, v) } }

    @Test
    fun resourcePortServiceNetworkDatabaseAndToolchainScriptsExist() {
        for (tool in listOf(
            RemoteSystemCommands.HOST_RESOURCES,
            RemoteSystemCommands.HOST_PORTS,
            RemoteSystemCommands.SERVICES,
            RemoteSystemCommands.NETWORK,
            RemoteSystemCommands.DATABASES,
            RemoteSystemCommands.TOOLCHAIN,
        )) {
            val command = RemoteSystemCommands.build(tool, JSONObject())
            assertNotNull("$tool must build a command", command)
            assertTrue("$tool must use a quoted heredoc", command!!.startsWith("sh <<'MHC_EOF'"))
            assertTrue("$tool must be bounded", command.length < 4096)
            assertTrue("$tool must end with a marker", command.trim().endsWith("MHC_EOF"))
        }
    }

    @Test
    fun generatedScriptsAreValidPosixSh() {
        for (tool in listOf(
            RemoteSystemCommands.HOST_RESOURCES,
            RemoteSystemCommands.HOST_PORTS,
            RemoteSystemCommands.SERVICES,
            RemoteSystemCommands.NETWORK,
            RemoteSystemCommands.DATABASES,
            RemoteSystemCommands.TOOLCHAIN,
            RemoteSystemCommands.FIREWALL,
        )) {
            val command = RemoteSystemCommands.build(tool, args("action" to "status"))
            val script = command!!.substringAfter("MHC_EOF\n").substringBefore("\nMHC_EOF")
            assertShSyntax(script, tool)
        }
    }

    @Test
    fun tlsAndDnsCommandsValidateInputs() {
        assertTrue(RemoteSystemCommands.build(RemoteSystemCommands.TLS, args("host" to "example.com"))!!.contains("openssl"))
        assertNull(RemoteSystemCommands.build(RemoteSystemCommands.TLS, args("host" to "bad host; rm -rf /")))
        assertNull(RemoteSystemCommands.build(RemoteSystemCommands.TLS, args("host" to "")))
        assertTrue(RemoteSystemCommands.build(RemoteSystemCommands.DNS, args("name" to "example.com"))!!.contains("getent"))
        assertNull(RemoteSystemCommands.build(RemoteSystemCommands.DNS, args("name" to "a b")))
    }

    @Test
    fun serviceActionIsValidatedAndQuoted() {
        val start = RemoteSystemCommands.build(
            RemoteSystemCommands.SERVICE_ACTION,
            args("unit" to "nginx", "action" to "restart"),
        )
        assertNotNull(start)
        assertTrue(start!!.contains("systemctl restart -- nginx"))
        assertTrue(start.contains("rc-service"))
        assertNull(RemoteSystemCommands.build(RemoteSystemCommands.SERVICE_ACTION, args("unit" to "nginx; rm -rf /", "action" to "start")))
        assertNull(RemoteSystemCommands.build(RemoteSystemCommands.SERVICE_ACTION, args("unit" to "nginx", "action" to "destroy")))
        // systemctl is never invoked by concatenation without validation.
        for (bad in listOf("a b", "\$(id)", "x|y", "`id`", "-rf")) {
            assertNull(RemoteSystemCommands.build(RemoteSystemCommands.SERVICE_ACTION, args("unit" to bad, "action" to "start")))
        }
    }

    @Test
    fun destructiveClassificationIsPerAction() {
        assertFalse(RemoteSystemCommands.isDestructive(RemoteSystemCommands.SERVICE_ACTION, args("action" to "restart")))
        assertTrue(RemoteSystemCommands.isDestructive(RemoteSystemCommands.SERVICE_ACTION, args("action" to "stop")))
        assertTrue(RemoteSystemCommands.isDestructive(RemoteSystemCommands.SERVICE_ACTION, args("action" to "disable")))
        assertFalse(RemoteSystemCommands.isDestructive(RemoteSystemCommands.FIREWALL, args("action" to "status")))
        assertTrue(RemoteSystemCommands.isDestructive(RemoteSystemCommands.FIREWALL, args("action" to "open")))
    }

    @Test
    fun databaseBackupValidatesEngineAndName() {
        assertTrue(
            RemoteSystemCommands.build(
                RemoteSystemCommands.DB_BACKUP,
                args("engine" to "postgres", "database" to "app_db"),
            )!!.contains("pg_dump"),
        )
        assertTrue(
            RemoteSystemCommands.build(
                RemoteSystemCommands.DB_BACKUP,
                args("engine" to "mysql", "database" to "app_db"),
            )!!.contains("mysqldump"),
        )
        assertNull(RemoteSystemCommands.build(RemoteSystemCommands.DB_BACKUP, args("engine" to "oracle", "database" to "x")))
        assertNull(RemoteSystemCommands.build(RemoteSystemCommands.DB_BACKUP, args("engine" to "postgres", "database" to "a;b")))
        assertNull(
            RemoteSystemCommands.build(
                RemoteSystemCommands.DB_BACKUP,
                args("engine" to "postgres", "database" to "app", "directory" to "relative/dir"),
            ),
        )
    }

    @Test
    fun firewallChangesAreValidatedAndRefuseToGuess() {
        val open = RemoteSystemCommands.build(
            RemoteSystemCommands.FIREWALL,
            args("action" to "open", "port" to 443, "protocol" to "tcp"),
        )!!
        assertTrue(open.contains("ufw allow 443/tcp"))
        assertTrue(open.contains("no-supported-firewall"))
        assertNull(RemoteSystemCommands.build(RemoteSystemCommands.FIREWALL, args("action" to "open", "port" to 0)))
        assertNull(RemoteSystemCommands.build(RemoteSystemCommands.FIREWALL, args("action" to "open", "port" to 99999)))
        assertNull(
            RemoteSystemCommands.build(
                RemoteSystemCommands.FIREWALL,
                args("action" to "open", "port" to 80, "protocol" to "sctp"),
            ),
        )
    }

    @Test
    fun newToolsAreRegisteredInTheCatalogAndTheToolsDispatchToThem() {
        for (tool in listOf(
            RemoteSystemCommands.HOST_RESOURCES,
            RemoteSystemCommands.HOST_PORTS,
            RemoteSystemCommands.SERVICES,
            RemoteSystemCommands.NETWORK,
            RemoteSystemCommands.DATABASES,
            RemoteSystemCommands.TOOLCHAIN,
            RemoteSystemCommands.TLS,
            RemoteSystemCommands.DNS,
            RemoteSystemCommands.SERVICE_ACTION,
            RemoteSystemCommands.DB_BACKUP,
            RemoteSystemCommands.FIREWALL,
        )) {
            assertNotNull("$tool missing from catalog", RemoteToolCatalog.find(tool))
        }
        // Argument-free tools must be built straight away…
        for (tool in listOf(
            RemoteSystemCommands.HOST_RESOURCES,
            RemoteSystemCommands.HOST_PORTS,
            RemoteSystemCommands.SERVICES,
            RemoteSystemCommands.NETWORK,
            RemoteSystemCommands.DATABASES,
            RemoteSystemCommands.TOOLCHAIN,
        )) {
            assertNotNull("$tool not built by RemoteTools", RemoteTools.buildCommand(tool, JSONObject()))
        }
        // …and argument-taking tools must build with valid arguments.
        assertNotNull(RemoteTools.buildCommand(RemoteSystemCommands.TLS, args("host" to "example.com")))
        assertNotNull(RemoteTools.buildCommand(RemoteSystemCommands.DNS, args("name" to "example.com")))
        assertNotNull(
            RemoteTools.buildCommand(
                RemoteSystemCommands.SERVICE_ACTION,
                args("unit" to "nginx", "action" to "status"),
            ),
        )
        assertNotNull(
            RemoteTools.buildCommand(
                RemoteSystemCommands.DB_BACKUP,
                args("engine" to "postgres", "database" to "app"),
            ),
        )
        assertNotNull(RemoteTools.buildCommand(RemoteSystemCommands.FIREWALL, args("action" to "status")))
    }

    @Test
    fun readOnlyToolsRunWithoutAPlanButMutationsDoNot() {
        val command = RemoteTools.buildCommand(RemoteToolCatalog.SSH_INVENTORY, JSONObject())!!
        var authorized: RemoteAuthorizationRequest? = null
        val result = RemoteTools.execute(
            profileId = "p1",
            toolName = RemoteToolCatalog.SSH_INVENTORY,
            arguments = JSONObject(),
            runner = RemoteCommandRunner { _, _ -> RemoteExecResult.Success("out", "", 0) },
            authorize = { request -> authorized = request; RemoteAuthorization.Allowed },
        )
        assertTrue(result is RemoteToolResult.Success)
        assertEquals(false, authorized!!.mutating)
        assertEquals(false, authorized!!.destructive)
        assertNotNull(command)

        val firewall = JSONObject().put("action", "open").put("port", 22)
        var firewallRequest: RemoteAuthorizationRequest? = null
        RemoteTools.execute(
            profileId = "p1",
            toolName = RemoteSystemCommands.FIREWALL,
            arguments = firewall,
            runner = RemoteCommandRunner { _, _ -> RemoteExecResult.Success("", "", 0) },
            authorize = { request -> firewallRequest = request; RemoteAuthorization.Denied("needs approval") },
        )
        assertTrue(firewallRequest!!.destructive)
        assertTrue(firewallRequest!!.mutating)
    }

    private fun assertShSyntax(script: String, label: String) {
        val file = File.createTempFile("mhc-syntax", ".sh")
        try {
            file.writeText(script)
            val process = ProcessBuilder("sh", "-n", file.absolutePath).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val code = process.waitFor()
            assertEquals("$label is not valid POSIX sh: $output", 0, code)
        } finally {
            file.delete()
        }
    }
}
