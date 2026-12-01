package com.mobileharness.code.permission

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for H1: the runtime scope (workspace roots + trusted hosts) must reach
 * [PermissionPolicy], and a path/host target that cannot be verified must never be auto-approved.
 */
class PermissionScopeTest {

    private val tmp = File(System.getProperty("java.io.tmpdir"), "mh-scope-${System.nanoTime()}").apply { mkdirs() }

    private fun rule(level: PermissionLevel = PermissionLevel.ALLOW_ALL) =
        PermissionRule("r", PermissionSubject.TOOL, "Write", level)

    // ---------- workspaceRoot ----------

    @Test
    fun `blank root path yields the project base directory`() {
        val base = File(tmp, "workspaces/p1").apply { mkdirs() }
        assertEquals(base.canonicalPath, PermissionScope.workspaceRoot(base.path, ""))
    }

    @Test
    fun `sub directory root path is joined inside the base`() {
        val base = File(tmp, "workspaces/p2").apply { mkdirs() }
        val expected = File(base, "app").apply { mkdirs() }.canonicalPath
        assertEquals(expected, PermissionScope.workspaceRoot(base.path, "app"))
    }

    @Test
    fun `root path escaping the base is rejected instead of widened`() {
        val base = File(tmp, "workspaces/p3").apply { mkdirs() }
        assertNull(PermissionScope.workspaceRoot(base.path, "../other"))
        assertNull(PermissionScope.workspaceRoot(base.path, "/etc"))
    }

    @Test
    fun `blank base directory is rejected`() {
        assertNull(PermissionScope.workspaceRoot("", "app"))
    }

    // ---------- hostsFrom ----------

    @Test
    fun `urls and host ports are reduced to bare lowercase hosts`() {
        val hosts = PermissionScope.hostsFrom(
            listOf(
                "https://API.Example.com:8443/v1",
                "root@build.example.org:22",
                "example.org.",
                "  ",
                "http://[::1]:8080/mcp",
            ),
        )
        assertTrue("api.example.com" in hosts)
        assertTrue("build.example.org" in hosts)
        assertTrue("example.org" in hosts)
        assertTrue("[::1]" in hosts)
        assertFalse(hosts.any { it.contains("/") || it.contains(" ") })
    }

    @Test
    fun `empty input yields an empty trust list`() {
        assertTrue(PermissionScope.hostsFrom(emptyList()).isEmpty())
    }

    // ---------- hostTargetFor (guest -> host translation) ----------

    @Test
    fun `guest path inside the project maps onto the host workspace`() {
        val workspace = File(tmp, "workspaces/p4").apply { mkdirs() }.canonicalPath
        val mapped = PermissionScope.hostTargetFor(workspace, "/workspace/demo", "/workspace/demo/src/Main.kt")
        assertEquals(File(workspace, "src/Main.kt").canonicalPath, mapped)
    }

    @Test
    fun `guest path escaping the project is not mapped inside`() {
        val workspace = File(tmp, "workspaces/p5").apply { mkdirs() }.canonicalPath
        val mapped = PermissionScope.hostTargetFor(workspace, "/workspace/demo", "/workspace/demo/../../etc/passwd")
        assertEquals("/workspace/demo/../../etc/passwd", mapped)
    }

    @Test
    fun `a different guest project is returned verbatim so the policy rejects it`() {
        val workspace = File(tmp, "workspaces/p6").apply { mkdirs() }.canonicalPath
        assertEquals(
            "/workspace/other/src/x.kt",
            PermissionScope.hostTargetFor(workspace, "/workspace/demo", "/workspace/other/src/x.kt"),
        )
    }

    @Test
    fun `guest internal state is not evaluated`() {
        val workspace = File(tmp, "workspaces/p7").apply { mkdirs() }.canonicalPath
        assertNull(PermissionScope.hostTargetFor(workspace, "/workspace/demo", "/root/.claude/settings.json"))
        assertNull(PermissionScope.hostTargetFor(workspace, "/workspace/demo", "/tmp/scratch"))
        assertNull(PermissionScope.hostTargetFor(workspace, "/workspace/demo", "src/relative.kt"))
    }

    // ---------- policy: unverified targets never auto-allow ----------

    @Test
    fun `a path target without a published scope is not auto-approved`() {
        val request = PermissionRequest(
            subject = PermissionSubject.TOOL,
            subjectId = "Write",
            targetPath = "/etc/passwd",
        )
        val decision = PermissionPolicy.decide(request, listOf(rule()), PermissionPolicy.Context())
        assertTrue(decision is PermissionDecision.NeedsApproval)
    }

    @Test
    fun `a host target without a trust list is not auto-approved`() {
        val request = PermissionRequest(
            subject = PermissionSubject.TOOL,
            subjectId = "Write",
            destinationHost = "evil.example.com",
        )
        val decision = PermissionPolicy.decide(request, listOf(rule()), PermissionPolicy.Context())
        assertTrue(decision is PermissionDecision.NeedsApproval)
    }

    @Test
    fun `in-scope path is still allowed under an allow-all rule`() {
        val request = PermissionRequest(
            subject = PermissionSubject.TOOL,
            subjectId = "Write",
            targetPath = "/data/workspaces/p1/src/Main.kt",
        )
        val decision = PermissionPolicy.decide(
            request,
            listOf(rule()),
            PermissionPolicy.Context(workspaceRoots = setOf("/data/workspaces/p1")),
        )
        assertTrue(decision is PermissionDecision.Allowed)
    }

    @Test
    fun `an explicit deny still beats an unverified target`() {
        val request = PermissionRequest(
            subject = PermissionSubject.TOOL,
            subjectId = "Write",
            targetPath = "/etc/passwd",
        )
        val decision = PermissionPolicy.decide(
            request,
            listOf(rule(PermissionLevel.DENY)),
            PermissionPolicy.Context(),
        )
        assertTrue(decision is PermissionDecision.Denied)
        assertEquals(DenialReason.EXPLICIT_DENY, (decision as PermissionDecision.Denied).reason)
    }

    @Test
    fun `emergency stop still beats everything, including an unverified target`() {
        val request = PermissionRequest(
            subject = PermissionSubject.TOOL,
            subjectId = "Write",
            targetPath = "/etc/passwd",
        )
        val decision = PermissionPolicy.decide(
            request,
            listOf(rule()),
            PermissionPolicy.Context(emergencyStopped = true, workspaceRoots = setOf("/data/workspaces/p1")),
        )
        assertTrue(decision is PermissionDecision.Denied)
        assertEquals(DenialReason.EMERGENCY_STOPPED, (decision as PermissionDecision.Denied).reason)
    }

    // ---------- controller wiring ----------

    @Test
    fun `the controller applies the published scope and withdraws it again`() {
        val root = File(tmp, "workspaces/p8").apply { mkdirs() }.canonicalPath
        try {
            PermissionController.setRuntimeScope(setOf(root), setOf("api.example.com"))

            val inside = PermissionController.decide(
                PermissionRequest(
                    subject = PermissionSubject.TOOL,
                    subjectId = "Write",
                    targetPath = "$root/src/Main.kt",
                ),
            )
            // No rule is persisted in this JVM, so fail-closed still wins - but NOT because of a
            // scope violation: the scope itself accepted the path.
            assertTrue(inside !is PermissionDecision.Denied)

            val outside = PermissionController.decide(
                PermissionRequest(
                    subject = PermissionSubject.TOOL,
                    subjectId = "Write",
                    targetPath = "/etc/passwd",
                ),
            )
            assertTrue(outside is PermissionDecision.Denied)
            assertEquals(DenialReason.OUTSIDE_WORKSPACE, (outside as PermissionDecision.Denied).reason)

            val untrusted = PermissionController.decide(
                PermissionRequest(
                    subject = PermissionSubject.TOOL,
                    subjectId = "Fetch",
                    destinationHost = "evil.example.com",
                ),
            )
            assertTrue(untrusted is PermissionDecision.Denied)
            assertEquals(DenialReason.UNTRUSTED_DESTINATION, (untrusted as PermissionDecision.Denied).reason)
        } finally {
            PermissionController.clearRuntimeScope()
        }
        assertTrue(PermissionController.currentScope().workspaceRoots.isEmpty())
        assertTrue(PermissionController.currentScope().trustedHosts.isEmpty())
    }

    @Test
    fun `the emergency stop always wins on the controller`() {
        try {
            PermissionController.emergencyStop.engage()
            val decision = PermissionController.decide(
                PermissionRequest(subject = PermissionSubject.TOOL, subjectId = "Write"),
            )
            assertTrue(decision is PermissionDecision.Denied)
            assertEquals(DenialReason.EMERGENCY_STOPPED, (decision as PermissionDecision.Denied).reason)
        } finally {
            PermissionController.emergencyStop.disengage()
        }
    }
}
