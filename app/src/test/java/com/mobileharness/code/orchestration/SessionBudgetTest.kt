package com.mobileharness.code.orchestration

import com.mobileharness.code.model.AgentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** F0: the pure execution-budget policy (not yet wired into the run loop). */
class SessionBudgetTest {

    @Test
    fun budgets_areLargeEnoughForRealAgentTasks() {
        AgentKind.entries.forEach { kind ->
            val budget = SessionBudgets.forAgent(kind)
            assertTrue("${kind.name} total budget too small", budget.totalMillis >= 30 * 60_000L)
            assertTrue("${kind.name} idle window too small", budget.idleMillis >= 5 * 60_000L)
            assertTrue("${kind.name} approval window too small", budget.approvalMillis >= 60_000L)
        }
    }

    @Test
    fun antigravityBudgetExceedsItsOwnPrintTimeout() {
        // AntigravityRuntimeBridge launches `agy` with `--print-timeout 60m`; the orchestrator must
        // never kill a session the bridge still considers valid.
        val budget = SessionBudgets.forAgent(AgentKind.ANTIGRAVITY)
        assertTrue(budget.totalMillis > 60 * 60_000L)
        assertTrue(budget.totalMillis > SessionBudgets.forAgent(AgentKind.CLAUDE_CODE).totalMillis)
    }

    @Test
    fun approvalWindowIsSmallerThanTotalBudget() {
        AgentKind.entries.forEach { kind ->
            val budget = SessionBudgets.forAgent(kind)
            assertTrue(budget.approvalMillis < budget.totalMillis)
            assertTrue(budget.idleMillis <= budget.totalMillis)
        }
    }

    @Test
    fun unknownAgentUsesConservativeDefaults() {
        assertEquals(SessionBudgets.CLI_TOTAL_MILLIS, SessionBudgets.forAgent(null).totalMillis)
    }

    @Test
    fun rejectInvalidBudgets() {
        val invalid = listOf<Triple<Long, Long, Long>>(
            Triple(0L, 1L, 1L),
            Triple(100L, 0L, 10L),
            Triple(100L, 200L, 10L),
            Triple(100L, 10L, 200L),
        )
        invalid.forEach { (total, idle, approval) ->
            val failed = runCatching { SessionBudget(total, idle, approval) }.isFailure
            assertTrue("expected rejection for total=$total idle=$idle approval=$approval", failed)
        }
    }
}
