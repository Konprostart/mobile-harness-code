package com.mobileharness.code.orchestration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F1-10: a plan interrupted by an app restart must never stay wedged in RUNNING. */
class OrchestrationResumeTest {

    @Test
    fun runningTaskBecomesFailedWithAnExplicitReason() {
        val running = OrchestrationTask(
            id = "a",
            title = "Implement",
            description = "",
            status = TaskStatus.RUNNING,
            assignedAgentId = AgentIds.CLAUDE_CODE,
        )

        val restored = OrchestrationResume.reclassifyInterrupted(listOf(running)).single()

        assertEquals(TaskStatus.FAILED, restored.status)
        assertEquals(OrchestrationResume.INTERRUPTED_REASON, restored.error)
        assertEquals(null, restored.assignedAgentId)
        // Never assumed to have succeeded, and never silently re-queued (it may have side effects).
        assertFalse(restored.status == TaskStatus.SUCCEEDED)
        assertFalse(restored.status == TaskStatus.PENDING)
    }

    @Test
    fun queuedTaskReturnsToPending() {
        val queued = OrchestrationTask(id = "a", title = "A", description = "", status = TaskStatus.QUEUED)
        assertEquals(TaskStatus.PENDING, OrchestrationResume.reclassifyInterrupted(listOf(queued)).single().status)
    }

    @Test
    fun terminalTasksAreUntouched() {
        val tasks = listOf(
            OrchestrationTask(id = "a", title = "A", description = "", status = TaskStatus.SUCCEEDED, result = "done"),
            OrchestrationTask(id = "b", title = "B", description = "", status = TaskStatus.FAILED, error = "boom"),
            OrchestrationTask(id = "c", title = "C", description = "", status = TaskStatus.CANCELLED),
            OrchestrationTask(id = "d", title = "D", description = "", status = TaskStatus.PENDING),
            OrchestrationTask(id = "e", title = "E", description = "", status = TaskStatus.BLOCKED, error = "lock"),
        )

        assertEquals(tasks, OrchestrationResume.reclassifyInterrupted(tasks))
    }

    @Test
    fun interruptedPlanIsDetectedSoTheCorrectionIsPersisted() {
        assertFalse(OrchestrationResume.hasInterrupted(listOf(OrchestrationTask(id = "a", title = "A", description = ""))))
        assertTrue(
            OrchestrationResume.hasInterrupted(
                listOf(OrchestrationTask(id = "a", title = "A", description = "", status = TaskStatus.RUNNING)),
            ),
        )
    }

    /** After reclassification the plan is no longer wedged: dependents can be evaluated again. */
    @Test
    fun reclassifiedPlanIsNoLongerStuck() {
        val plan = listOf(
            OrchestrationTask(id = "a", title = "A", description = "", status = TaskStatus.RUNNING),
            OrchestrationTask(id = "b", title = "B", description = "", dependencies = listOf("a")),
        )

        val restored = OrchestrationResume.reclassifyInterrupted(plan)

        assertTrue(OrchestrationGraph.anyFailed(restored))
        // "b" stays pending, but it is now blocked by a *reported failure* the user can act on,
        // rather than by a phantom RUNNING task that can never finish.
        assertEquals(TaskStatus.PENDING, restored.single { it.id == "b" }.status)
        assertTrue(OrchestrationGraph.readyTasks(restored).isEmpty())
    }
}
