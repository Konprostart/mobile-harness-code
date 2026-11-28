package com.mobileharness.code.vps

import com.mobileharness.code.permission.PermissionLevel
import com.mobileharness.code.permission.PermissionSubject
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteToolHostTest {

    private val servers = mapOf(
        "vps-1" to RemoteServerRef("vps-1", "VPS 1", "1.2.3.4:22"),
        "vps-2" to RemoteServerRef("vps-2", "VPS 2", "5.6.7.8:22"),
    )
    private fun resolve(ref: String): RemoteServerRef? = servers[ref] ?: servers.values.firstOrNull { it.name == ref }

    @Test
    fun agentCatalogExposesReadOnlyToolsAndPlanTool() {
        val names = RemoteAgentTools.catalog().map { it.name }.toSet()
        assertTrue(RemoteToolCatalog.SSH_INVENTORY in names)
        assertTrue(RemoteToolCatalog.SSH_READ in names)
        assertTrue(RemoteToolCatalog.SSH_LOGS in names)
        assertTrue(RemotePlanBuilder.SUBMIT_PLAN_TOOL in names)
        assertFalse(RemoteToolCatalog.SSH_EXEC in names)
        assertFalse(RemoteToolCatalog.SSH_PACKAGE in names)
    }

    @Test
    fun planBuilderResolvesServersAndClassifiesDestructive() {
        val steps = JSONArray().put(JSONObject().put("profile", "VPS 1").put("title", "Update").put("command", "apt-get update -y"))
        val plan = RemotePlanBuilder.build("update", steps, ::resolve).getOrThrow()
        assertEquals(1, plan.steps.size)
        assertEquals("vps-1", plan.steps[0].profileId)
        assertTrue(plan.steps[0].mutating)
        assertFalse(plan.steps[0].destructive)
    }

    @Test
    fun planBuilderFlagsDestructiveCommandEvenWithoutFlag() {
        val steps = JSONArray().put(JSONObject().put("profile", "vps-2").put("title", "Wipe").put("command", "rm -rf /var/www"))
        val plan = RemotePlanBuilder.build("wipe", steps, ::resolve).getOrThrow()
        assertTrue(plan.steps[0].destructive)
    }

    @Test
    fun planBuilderRejectsUnknownServer() {
        val steps = JSONArray().put(JSONObject().put("profile", "ghost").put("title", "x").put("command", "true"))
        val result = RemotePlanBuilder.build("x", steps, ::resolve)
        assertTrue(result.isFailure)
    }

    @Test
    fun planBuilderRejectsEmptySteps() {
        val result = RemotePlanBuilder.build("x", JSONArray(), ::resolve)
        assertTrue(result.isFailure)
    }

    @Test
    fun planGrantsProduceOneSessionRulePerServer() {
        val steps = listOf(
            com.mobileharness.code.vps.RemotePlanStep(profileId = "vps-1", title = "a", command = "true"),
            com.mobileharness.code.vps.RemotePlanStep(profileId = "vps-1", title = "b", command = "true"),
            com.mobileharness.code.vps.RemotePlanStep(profileId = "vps-2", title = "c", command = "true"),
        )
        val plan = RemotePlan(goal = "g", steps = steps)
        val rules = RemotePlanGrants.planRules(plan, "nonce")
        assertEquals(setOf("vps-1", "vps-2"), rules.map { it.subjectId }.toSet())
        assertTrue(rules.all { it.subject == PermissionSubject.REMOTE && it.level == PermissionLevel.ALLOW_SESSION })
    }

    @Test
    fun restoreToolIsInCatalogAndValidatesPaths() {
        assertNotNull(RemoteToolCatalog.find(RemoteToolCatalog.SSH_RESTORE))
        val cmd = RemoteTools.buildCommand(
            RemoteToolCatalog.SSH_RESTORE,
            JSONObject().put("archive", "/root/mhc-backups/a.tar.gz").put("target", "/opt/app"),
        )
        assertNotNull(cmd)
        assertTrue(cmd!!.contains("tar -xzf"))
        assertNull(RemoteTools.buildCommand(RemoteToolCatalog.SSH_RESTORE, JSONObject().put("archive", "../a.tar.gz").put("target", "/opt")))
        assertNull(RemoteTools.buildCommand(RemoteToolCatalog.SSH_RESTORE, JSONObject().put("archive", "/a.tar.gz").put("target", "relative")))
    }
}
