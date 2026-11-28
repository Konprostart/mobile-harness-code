package com.mobileharness.code.vps

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteToolsTest {
    private val allowAll = { _: RemoteAuthorizationRequest -> RemoteAuthorization.Allowed }

    private fun runner(responses: Map<String, RemoteExecResult>): RemoteCommandRunner =
        RemoteCommandRunner { _, cmd ->
            responses.entries.firstOrNull { cmd.contains(it.key) }?.value
                ?: RemoteExecResult.Success("", "", 0)
        }

    @Test
    fun catalogHasExpectedTools() {
        val names = RemoteToolCatalog.catalog().map { it.name }.toSet()
        assertTrue(RemoteToolCatalog.SSH_EXEC in names)
        assertTrue(RemoteToolCatalog.SSH_INVENTORY in names)
        assertTrue(RemoteToolCatalog.SSH_BACKUP in names)
    }

    @Test
    fun unknownToolFails() {
        val result = RemoteTools.execute("vps", "nope", JSONObject(), runner(emptyMap()), allowAll)
        assertTrue(result is RemoteToolResult.Failure)
    }

    @Test
    fun readOnlyInventoryExecutesAndReturnsOutput() {
        val result = RemoteTools.execute(
            "vps-1",
            RemoteToolCatalog.SSH_INVENTORY,
            JSONObject(),
            runner(mapOf("MHC_HOSTNAME" to RemoteExecResult.Success("MHC_HOSTNAME=h", "", 0))),
            allowAll,
        )
        assertTrue(result is RemoteToolResult.Success)
        assertTrue((result as RemoteToolResult.Success).text.contains("MHC_HOSTNAME=h"))
    }

    @Test
    fun deniedAuthorizationDoesNotRunCommand() {
        var ran = false
        val runner = RemoteCommandRunner { _, _ -> ran = true; RemoteExecResult.Success("", "", 0) }
        val result = RemoteTools.execute(
            "vps-1",
            RemoteToolCatalog.SSH_EXEC,
            JSONObject().put("command", "rm -rf /tmp/x"),
            runner,
            { RemoteAuthorization.Denied("destructive needs approval") },
        )
        assertTrue(result is RemoteToolResult.Denied)
        assertTrue(!ran)
    }

    @Test
    fun destructiveCommandIsFlaggedInAuthorizationRequest() {
        var seen: RemoteAuthorizationRequest? = null
        RemoteTools.execute(
            "vps-1",
            RemoteToolCatalog.SSH_EXEC,
            JSONObject().put("command", "rm -rf /var/www"),
            runner(emptyMap()),
            { req -> seen = req; RemoteAuthorization.Allowed },
        )
        assertTrue(seen!!.destructive)
    }

    @Test
    fun invalidPathIsRejectedForRead() {
        assertNull(RemoteTools.buildCommand(RemoteToolCatalog.SSH_READ, JSONObject().put("path", "../etc/passwd")))
        assertNull(RemoteTools.buildCommand(RemoteToolCatalog.SSH_READ, JSONObject().put("path", "etc/passwd")))
        assertNotNull(RemoteTools.buildCommand(RemoteToolCatalog.SSH_READ, JSONObject().put("path", "/etc/hostname")))
    }

    @Test
    fun systemdUnitAndActionAreValidated() {
        assertNull(RemoteTools.buildCommand(RemoteToolCatalog.SSH_SYSTEMD, JSONObject().put("unit", "bad; rm -rf /").put("action", "start")))
        assertNull(RemoteTools.buildCommand(RemoteToolCatalog.SSH_SYSTEMD, JSONObject().put("unit", "nginx").put("action", "explode")))
        assertNotNull(RemoteTools.buildCommand(RemoteToolCatalog.SSH_SYSTEMD, JSONObject().put("unit", "nginx").put("action", "restart")))
    }

    @Test
    fun writeUsesBase64SoContentSurvivesShell() {
        val cmd = RemoteTools.buildCommand(
            RemoteToolCatalog.SSH_WRITE,
            JSONObject().put("path", "/root/app/.env").put("content", "KEY=value\nLINE2"),
        )
        assertNotNull(cmd)
        assertTrue(cmd!!.contains("base64 -d"))
    }

    @Test
    fun nonZeroExitIsReportedAsFailure() {
        val result = RemoteTools.execute(
            "vps-1",
            RemoteToolCatalog.SSH_EXEC,
            JSONObject().put("command", "false"),
            runner(mapOf("false" to RemoteExecResult.Success("", "boom", 1))),
            allowAll,
        )
        assertTrue(result is RemoteToolResult.Failure)
        assertTrue((result as RemoteToolResult.Failure).message.contains("1"))
    }
}
