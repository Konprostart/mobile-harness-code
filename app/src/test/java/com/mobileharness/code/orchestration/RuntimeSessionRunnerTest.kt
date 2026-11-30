package com.mobileharness.code.orchestration

import com.mobileharness.code.model.RiskLevel
import com.mobileharness.code.model.RuntimeEvent
import com.mobileharness.code.model.ToolRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F1: characterizes and proves the fixed runtime-session execution seam.
 *
 * Covers the four defects the F0 characterization documented: the 5 s cap, the conflation of
 * cancel/timeout/denial/error, orphaned CLI processes on cancellation, and ignored tool approvals.
 */
class RuntimeSessionRunnerTest {

    private class FakeHandle(
        private val onStart: suspend (MutableSharedFlow<RuntimeEvent>) -> Unit = {},
    ) : RuntimeSessionHandle {
        val bus = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 256)
        var started = false
        var stopped = false
        val approvals = mutableListOf<Pair<ToolRequest, Boolean>>()

        override val events: Flow<RuntimeEvent> get() = bus

        override suspend fun start() {
            started = true
            onStart(bus)
        }

        override suspend fun stop() {
            stopped = true
        }

        override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {
            approvals += request to approved
        }
    }

    private fun toolRequest(tool: String = "Bash") = ToolRequest(
        sessionId = "s1",
        toolName = tool,
        explanation = "run the test suite",
        commandPreview = "./gradlew test",
        risk = RiskLevel.REVIEW,
    )

    private fun generousBudget() = SessionBudget(
        totalMillis = 60 * 60_000L,
        idleMillis = 30 * 60_000L,
        approvalMillis = 5 * 60_000L,
    )

    // --- Terminal outcomes -------------------------------------------------------

    @Test
    fun run_returnsAssistantTextOnSessionCompleted() = runBlocking {
        val handle = FakeHandle(onStart = { bus ->
            bus.emit(RuntimeEvent.SessionStarted("s1"))
            bus.emit(RuntimeEvent.AssistantDelta("s1", "hello "))
            bus.emit(RuntimeEvent.AssistantDelta("s1", "world"))
            bus.emit(RuntimeEvent.SessionCompleted("s1"))
        })

        val outcome = RuntimeSessionRunner(AgentIds.CLAUDE_CODE, generousBudget()).run(handle)

        assertTrue(handle.started)
        assertEquals(SessionOutcome.Completed("hello world"), outcome)
    }

    @Test
    fun run_reportsFailureReasonOnSessionFailed() = runBlocking {
        val handle = FakeHandle(onStart = { bus ->
            bus.emit(RuntimeEvent.SessionStarted("s1"))
            bus.emit(RuntimeEvent.SessionFailed("s1", "compile error"))
        })

        val outcome = RuntimeSessionRunner(AgentIds.DEEPSEEK_HARNESS, generousBudget()).run(handle)

        assertEquals(SessionOutcome.Failed("", "compile error"), outcome)
    }

    @Test
    fun run_ignoresDeltasFromAnotherSession() = runBlocking {
        val handle = FakeHandle(onStart = { bus ->
            bus.emit(RuntimeEvent.SessionStarted("s1"))
            bus.emit(RuntimeEvent.AssistantDelta("other", "stale"))
            bus.emit(RuntimeEvent.AssistantDelta("s1", "fresh"))
            bus.emit(RuntimeEvent.SessionCompleted("s1"))
        })

        val outcome = RuntimeSessionRunner(AgentIds.CLAUDE_CODE, generousBudget()).run(handle)

        assertEquals(SessionOutcome.Completed("fresh"), outcome)
    }

    @Test
    fun run_reportsLaunchExceptionAsFailure() = runBlocking {
        val handle = object : RuntimeSessionHandle {
            override val events: Flow<RuntimeEvent> = MutableSharedFlow()
            override suspend fun start() = throw IllegalStateException("no runtime installed")
            override suspend fun stop() = Unit
            override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) = Unit
        }

        val outcome = RuntimeSessionRunner(AgentIds.CLAUDE_CODE, generousBudget()).run(handle)

        assertEquals(SessionOutcome.Failed("", "no runtime installed"), outcome)
    }

    // --- F1-1: the 5 second cap is gone -----------------------------------------

    /**
     * The regression test for the reported defect: a session whose terminal event arrives after more
     * than five seconds must succeed. Uses real wall-clock time on purpose — it proves the run loop
     * no longer fails a slow-but-healthy agent.
     */
    @Test
    fun run_succeedsWhenTerminalEventArrivesAfterMoreThanFiveSeconds() = runBlocking {
        val handle = FakeHandle(onStart = { bus ->
            bus.emit(RuntimeEvent.SessionStarted("s1"))
            bus.emit(RuntimeEvent.AssistantDelta("s1", "working..."))
            // 6 s total, i.e. strictly beyond the old hard-coded 5 s cap.
            delay(3_000)
            bus.emit(RuntimeEvent.AssistantDelta("s1", " still working..."))
            delay(3_000)
            bus.emit(RuntimeEvent.SessionCompleted("s1"))
        })

        val startedAt = System.currentTimeMillis()
        val outcome = RuntimeSessionRunner(AgentIds.DEEPSEEK_HARNESS, generousBudget()).run(handle)
        val elapsed = System.currentTimeMillis() - startedAt

        assertTrue("expected the run to take over 5s, took ${elapsed}ms", elapsed > 5_000)
        assertEquals(SessionOutcome.Completed("working... still working..."), outcome)
    }

    @Test
    fun run_idleWatchdogStopsSilentSession() = runBlocking {
        val handle = FakeHandle(onStart = { bus -> bus.emit(RuntimeEvent.SessionStarted("s1")) })
        val budget = SessionBudget(totalMillis = 30_000L, idleMillis = 200L, approvalMillis = 1_000L)

        val outcome = RuntimeSessionRunner(AgentIds.CLAUDE_CODE, budget).run(handle)

        assertTrue(outcome is SessionOutcome.TimedOut)
        assertTrue("the silent session must be stopped", (outcome as SessionOutcome.TimedOut).idle)
        assertTrue(handle.stopped)
    }

    @Test
    fun run_idleWatchdogIsResetByEveryEvent() = runBlocking {
        val handle = FakeHandle(onStart = { bus -> bus.emit(RuntimeEvent.SessionStarted("s1")) })
        val budget = SessionBudget(totalMillis = 30_000L, idleMillis = 400L, approvalMillis = 1_000L)
        val runner = RuntimeSessionRunner(AgentIds.CLAUDE_CODE, budget)
        // Emit a delta every 100 ms for 1.2 s: total wall time far exceeds the idle window, but the
        // watchdog must never fire because the agent keeps reporting progress.
        val emitter = launch {
            repeat(12) {
                handle.bus.emit(RuntimeEvent.AssistantDelta("s1", "tick"))
                delay(100)
            }
            handle.bus.emit(RuntimeEvent.SessionCompleted("s1"))
        }

        val outcome = runner.run(handle)
        emitter.cancel()

        assertTrue("busy agent must not be reported as idle", outcome is SessionOutcome.Completed)
    }

    @Test
    fun run_totalBudgetStopsLongRunningSession() = runBlocking {
        val handle = FakeHandle(onStart = { bus -> bus.emit(RuntimeEvent.SessionStarted("s1")) })
        val budget = SessionBudget(totalMillis = 400L, idleMillis = 350L, approvalMillis = 300L, cancelPollMillis = 50L)
        val emitter = launch {
            repeat(60) {
                handle.bus.emit(RuntimeEvent.AssistantDelta("s1", "tick"))
                delay(50)
            }
        }

        val outcome = RuntimeSessionRunner(AgentIds.CLAUDE_CODE, budget).run(handle)
        emitter.cancel()

        assertTrue(outcome is SessionOutcome.TimedOut)
        assertFalse("a busy session must time out on the total budget, not the idle one", (outcome as SessionOutcome.TimedOut).idle)
    }

    // --- F1-2: the five outcomes are distinct ------------------------------------

    @Test
    fun outcomes_areDistinctTypes() {
        val outcomes = listOf(
            SessionOutcome.Completed("ok"),
            SessionOutcome.Failed("", "boom"),
            SessionOutcome.TimedOut("", idle = true),
            SessionOutcome.Cancelled(""),
            SessionOutcome.Denied("", "nope"),
        )
        assertEquals(outcomes.size, outcomes.map { it::class }.distinct().size)
    }

    @Test
    fun outcomes_mapToDistinctAgentExecutionErrors() {
        val errors = listOf(
            SessionOutcome.Completed("ok"),
            SessionOutcome.Failed("", "boom"),
            SessionOutcome.TimedOut("", idle = true),
            SessionOutcome.TimedOut("", idle = false),
            SessionOutcome.Cancelled(""),
            SessionOutcome.Denied("", "rejected"),
        ).map { it.toAgentExecution(AgentIds.CLAUDE_CODE).error }
        assertEquals("every outcome must be distinguishable", errors.size, errors.distinct().size)
    }

    @Test
    fun completedOutcomeMapsToSuccessfulExecution() {
        val execution = SessionOutcome.Completed("shipped").toAgentExecution(AgentIds.GOOSE)
        assertTrue(execution.success)
        assertEquals("shipped", execution.output)
        assertEquals(AgentIds.GOOSE, execution.agentId)
    }

    // --- F1-3: cancellation stops the session ------------------------------------

    @Test
    fun cancellation_stopsTheBridgeAndDoesNotLeaveAProcess() = runBlocking {
        val handle = FakeHandle(onStart = { bus -> bus.emit(RuntimeEvent.SessionStarted("s1")) })
        val runner = RuntimeSessionRunner(AgentIds.CLAUDE_CODE, generousBudget())

        val job = launch { runner.run(handle) }
        delay(120)
        job.cancel()
        job.join()

        assertTrue("a cancelled run must stop the bridge", handle.stopped)
    }

    @Test
    fun cooperativeCancel_returnsCancelledAndStopsSession() = runBlocking {
        val handle = FakeHandle(onStart = { bus -> bus.emit(RuntimeEvent.SessionStarted("s1")) })
        val runner = RuntimeSessionRunner(
            AgentIds.CLAUDE_CODE,
            SessionBudget(totalMillis = 30_000L, idleMillis = 10_000L, approvalMillis = 1_000L, cancelPollMillis = 50L),
            shouldCancel = { true },
        )

        val outcome = runner.run(handle)

        assertTrue(outcome is SessionOutcome.Cancelled)
        assertTrue(handle.stopped)
    }

    // --- F1-4: interactive approvals ---------------------------------------------

    @Test
    fun approval_rejectionEndsRunAsDeniedAndRejectsOnBridge() = runBlocking {
        val request = toolRequest()
        val handle = FakeHandle(onStart = { bus ->
            bus.emit(RuntimeEvent.SessionStarted("s1"))
            bus.emit(RuntimeEvent.ToolRequested("s1", request))
        })
        val runner = RuntimeSessionRunner(
            AgentIds.CLAUDE_CODE,
            generousBudget(),
            requestApproval = { ApprovalOutcome.REJECTED },
        )

        val outcome = runner.run(handle)

        assertTrue(outcome is SessionOutcome.Denied)
        assertEquals(listOf(request to false), handle.approvals)
    }

    @Test
    fun approval_approvalLetsTheSessionContinueToCompletion() = runBlocking {
        val request = toolRequest()
        val handle = FakeHandle(onStart = { bus ->
            bus.emit(RuntimeEvent.SessionStarted("s1"))
            bus.emit(RuntimeEvent.ToolRequested("s1", request))
        })
        val runner = RuntimeSessionRunner(
            AgentIds.GOOSE,
            generousBudget(),
            requestApproval = {
                // The bridge keeps streaming after the user approves.
                handle.bus.emit(RuntimeEvent.AssistantDelta("s1", "applied"))
                handle.bus.emit(RuntimeEvent.SessionCompleted("s1"))
                ApprovalOutcome.APPROVED
            },
        )

        val outcome = runner.run(handle)

        assertEquals(SessionOutcome.Completed("applied"), outcome)
        assertEquals(listOf(request to true), handle.approvals)
    }

    @Test
    fun approval_expiredWindowIsARejectionNeverAnApproval() = runBlocking {
        val request = toolRequest()
        val handle = FakeHandle(onStart = { bus ->
            bus.emit(RuntimeEvent.SessionStarted("s1"))
            bus.emit(RuntimeEvent.ToolRequested("s1", request))
        })
        val runner = RuntimeSessionRunner(
            AgentIds.CLAUDE_CODE,
            generousBudget(),
            requestApproval = { ApprovalOutcome.TIMED_OUT },
        )

        val outcome = runner.run(handle)

        assertTrue(outcome is SessionOutcome.Denied)
        assertEquals(listOf(request to false), handle.approvals)
    }

    @Test
    fun approval_withoutHandlerNeverAutoApproves() = runBlocking {
        val request = toolRequest()
        val handle = FakeHandle(onStart = { bus ->
            bus.emit(RuntimeEvent.SessionStarted("s1"))
            bus.emit(RuntimeEvent.ToolRequested("s1", request))
        })
        val budget = SessionBudget(totalMillis = 30_000L, idleMillis = 200L, approvalMillis = 1_000L)

        val outcome = RuntimeSessionRunner(AgentIds.CLAUDE_CODE, budget).run(handle)

        assertTrue(handle.approvals.isEmpty())
        assertTrue(outcome is SessionOutcome.TimedOut)
    }

    @Test
    fun approvalDoesNotConsumeTheAgentIdleBudget() = runBlocking {
        // Idle window is much shorter than the simulated human decision; the run must still succeed.
        val handle = FakeHandle(onStart = { bus ->
            bus.emit(RuntimeEvent.SessionStarted("s1"))
            bus.emit(RuntimeEvent.ToolRequested("s1", toolRequest()))
        })
        val budget = SessionBudget(totalMillis = 30_000L, idleMillis = 200L, approvalMillis = 5_000L)
        val runner = RuntimeSessionRunner(
            AgentIds.CLAUDE_CODE,
            budget,
            requestApproval = {
                delay(500) // longer than idleMillis: a thinking human must not look like a hung agent
                handle.bus.emit(RuntimeEvent.SessionCompleted("s1"))
                ApprovalOutcome.APPROVED
            },
        )

        val outcome = runner.run(handle)

        assertTrue(outcome is SessionOutcome.Completed)
    }

    @Test
    fun agentAccessorReportsTheConfiguredAgent() {
        assertEquals(AgentIds.ANTIGRAVITY, RuntimeSessionRunner(AgentIds.ANTIGRAVITY).agent())
        assertNotEquals(AgentIds.CLAUDE_CODE, RuntimeSessionRunner(AgentIds.GOOSE).agent())
    }
}
