package com.mobileharness.code.vps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePlanTest {
    private val allowAll = { _: RemoteAuthorizationRequest -> RemoteAuthorization.Allowed }

    private fun okRunner(): RemoteCommandRunner = RemoteCommandRunner { _, _ -> RemoteExecResult.Success("ok", "", 0) }

    private fun plan(vararg steps: RemotePlanStep) = RemotePlan(goal = "g", steps = steps.toList())

    @Test
    fun successfulPlanRunsEveryStepAndCheckpoints() {
        val checkpoints = mutableListOf<RemotePlan>()
        val steps = listOf(
            RemotePlanStep(profileId = "a", title = "s1", command = "true"),
            RemotePlanStep(profileId = "b", title = "s2", command = "true"),
        )
        val result = RemotePlanExecutor(okRunner(), allowAll).execute(plan(*steps.toTypedArray())) { checkpoints += it }
        assertEquals(RemotePlanStatus.SUCCEEDED, result.status)
        assertTrue(result.steps.all { it.status == RemoteStepStatus.SUCCEEDED })
        assertTrue(checkpoints.size >= 3) // initial + per-step + final
    }

    @Test
    fun alreadySucceededStepsAreSkippedOnRerun() {
        var ran = 0
        val runner = RemoteCommandRunner { _, _ -> ran++; RemoteExecResult.Success("", "", 0) }
        val done = RemotePlanStep(profileId = "a", title = "done", command = "true", status = RemoteStepStatus.SUCCEEDED)
        val pending = RemotePlanStep(profileId = "a", title = "pending", command = "true")
        val result = RemotePlanExecutor(runner, allowAll).execute(plan(done, pending))
        assertEquals(1, ran) // only the pending step executed
        assertEquals(RemotePlanStatus.SUCCEEDED, result.status)
    }

    @Test
    fun destructiveStepIsDeniedAndPlanFails() {
        val destructive = RemotePlanStep(profileId = "a", title = "rm", command = "rm -rf /var/www", destructive = true)
        val result = RemotePlanExecutor(
            okRunner(),
            { RemoteAuthorization.Denied("destructive needs approval") },
        ).execute(plan(destructive))
        assertEquals(RemotePlanStatus.FAILED, result.status)
        assertEquals(RemoteStepStatus.DENIED, result.steps[0].status)
    }

    @Test
    fun nonZeroExitFailsThePlan() {
        val runner = RemoteCommandRunner { _, _ -> RemoteExecResult.Success("", "", 1) }
        val step = RemotePlanStep(profileId = "a", title = "x", command = "false")
        val result = RemotePlanExecutor(runner, allowAll).execute(plan(step))
        assertEquals(RemotePlanStatus.FAILED, result.status)
        assertEquals(RemoteStepStatus.FAILED, result.steps[0].status)
    }

    @Test
    fun runnerFailureIsRecordedAsFailedStep() {
        val runner = RemoteCommandRunner { _, _ -> RemoteExecResult.Failure("auth failed") }
        val step = RemotePlanStep(profileId = "a", title = "x", command = "true")
        val result = RemotePlanExecutor(runner, allowAll).execute(plan(step))
        assertEquals(RemotePlanStatus.FAILED, result.status)
        assertEquals("auth failed", result.steps[0].error)
    }

    @Test
    fun planRoundTripsThroughJson() {
        val p = RemotePlan(
            id = "plan-1",
            goal = "install nginx",
            steps = listOf(RemotePlanStep(profileId = "a", title = "apt", command = "apt-get install -y nginx", destructive = false)),
            status = RemotePlanStatus.APPROVED,
        )
        val parsed = RemotePlan.fromJson(org.json.JSONObject(p.toJson().toString()))
        assertEquals("plan-1", parsed.id)
        assertEquals(1, parsed.steps.size)
        assertEquals("a", parsed.steps[0].profileId)
        assertEquals(RemotePlanStatus.APPROVED, parsed.status)
    }

    @Test
    fun targetProfileIdsAggregatesAllServers() {
        val p = plan(
            RemotePlanStep(profileId = "a", title = "1", command = "true"),
            RemotePlanStep(profileId = "b", title = "2", command = "true"),
            RemotePlanStep(profileId = "a", title = "3", command = "true"),
        )
        assertEquals(setOf("a", "b"), p.targetProfileIds())
    }
}
