package com.mobileharness.code.orchestration

/**
 * Restart safety for a persisted orchestration plan.
 *
 * When the app dies mid-step the persisted plan still says RUNNING for the task that was in flight.
 * Nothing is executing any more, so leaving it RUNNING would wedge the plan forever: no task is
 * ready (RUNNING is not PENDING) and the dependents can never unblock.
 *
 * The chosen behaviour is deliberately fail-closed: an interrupted task becomes FAILED with an
 * explicit reason. It is never assumed to have succeeded, and it is never silently re-queued —
 * re-running a task that may already have mutated the workspace has to be the user's explicit
 * decision, not an automatic side effect of launching the app.
 *
 * QUEUED tasks (assigned but never started) are safely returned to PENDING; they had no side effects.
 */
object OrchestrationResume {
    const val INTERRUPTED_REASON = "Interrupted: the app stopped while this task was running."

    fun reclassifyInterrupted(tasks: List<OrchestrationTask>): List<OrchestrationTask> = tasks.map { task ->
        when (task.status) {
            TaskStatus.RUNNING -> task.copy(
                status = TaskStatus.FAILED,
                error = INTERRUPTED_REASON,
                assignedAgentId = null,
            )
            TaskStatus.QUEUED -> task.copy(status = TaskStatus.PENDING)
            else -> task
        }
    }

    /** True when [tasks] actually needed reclassification (so callers can skip a needless write). */
    fun hasInterrupted(tasks: List<OrchestrationTask>): Boolean =
        tasks.any { it.status == TaskStatus.RUNNING || it.status == TaskStatus.QUEUED }
}
