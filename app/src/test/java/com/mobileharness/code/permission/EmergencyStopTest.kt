package com.mobileharness.code.permission

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The global kill switch, now actually reachable from the orchestrator UI.
 *
 * v1.26.0 shipped [EmergencyStop] wired into [PermissionPolicy] but with zero production callers of
 * [EmergencyStop.engage], so nothing could ever engage it. These tests pin the state machine itself;
 * `OrchestrationWiringTest.emergencyStopStopsAndBlocksExecution` pins the UI glue that drives it.
 */
class EmergencyStopTest {

    private val request = PermissionRequest(
        subject = PermissionSubject.TOOL,
        subjectId = "Bash",
        operation = "run a build",
        projectId = "p1",
        workspacePath = "/workspace/p1",
        mutating = false,
    )

    @Test
    fun `engage blocks every permission decision regardless of allow all`() {
        val stop = EmergencyStop()
        val allowAll = listOf(PermissionRule("r", PermissionSubject.TOOL, "Bash", PermissionLevel.ALLOW_ALL))

        assertTrue(PermissionPolicy.decide(request, allowAll) !is PermissionDecision.Denied)

        stop.engage()
        val denied = PermissionPolicy.decide(request, allowAll, stop.toContext())

        assertTrue(denied is PermissionDecision.Denied)
        assertEquals(DenialReason.EMERGENCY_STOPPED, (denied as PermissionDecision.Denied).reason)
    }

    @Test
    fun `disengage restores normal decisions`() {
        val stop = EmergencyStop()
        val allowAll = listOf(PermissionRule("r", PermissionSubject.TOOL, "Bash", PermissionLevel.ALLOW_ALL))

        stop.engage()
        assertTrue(PermissionPolicy.decide(request, allowAll, stop.toContext()) is PermissionDecision.Denied)

        stop.disengage()
        assertTrue(PermissionPolicy.decide(request, allowAll, stop.toContext()) !is PermissionDecision.Denied)
    }

    @Test
    fun `state and context track the switch`() {
        val stop = EmergencyStop()
        assertFalse(stop.engaged)
        assertFalse(stop.toContext().emergencyStopped)

        stop.engage()
        assertTrue(stop.engaged)
        assertTrue(stop.toContext().emergencyStopped)

        stop.disengage()
        assertFalse(stop.engaged)
        assertFalse(stop.toContext().emergencyStopped)
    }

    @Test
    fun `observer is notified on both transitions`() {
        val stop = EmergencyStop()
        val seen = mutableListOf<Boolean>()
        stop.observe { seen.add(it) }

        stop.engage()
        stop.disengage()

        assertEquals(listOf(true, false), seen)
    }
}
