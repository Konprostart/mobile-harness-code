package com.mobileharness.code.orchestration

import com.mobileharness.code.model.AgentKind

/**
 * Execution budget for ONE real CLI-agent session.
 *
 * Three distinct limits, because they answer three different questions:
 *
 * - [totalMillis] — hard ceiling on the whole session. Prevents a wedged child process from holding
 *   the orchestrator forever.
 * - [idleMillis] — how long the session may stay silent (no event at all) before it is treated as
 *   hung. This is the limit that must never be confused with "the agent is thinking": a working
 *   agent streams deltas, so silence means stuck.
 * - [approvalMillis] — how long the user has to answer an interactive tool-approval prompt. Kept
 *   separate on purpose: a slow human decision must never be charged against the agent's own work
 *   budget, and an unanswered prompt is a *denial* (fail-closed), never an automatic approval.
 *
 * [cancelPollMillis] bounds how long the run loop waits for the next event before re-checking the
 * cooperative cancel/kill-switch flag, so an engaged emergency stop is noticed promptly.
 *
 * The values are derived from what the bridges themselves declare (see [SessionBudgets.forAgent]),
 * not from guesswork, and are deliberately generous: an agent that legitimately runs for minutes of
 * tool use must never be failed for being quiet for a few seconds.
 */
data class SessionBudget(
    val totalMillis: Long,
    val idleMillis: Long,
    val approvalMillis: Long,
    val cancelPollMillis: Long = DEFAULT_CANCEL_POLL_MILLIS,
) {
    init {
        require(totalMillis > 0) { "totalMillis must be positive" }
        require(idleMillis in 1..totalMillis) { "idleMillis must be within (0, totalMillis]" }
        require(approvalMillis in 1..totalMillis) { "approvalMillis must be within (0, totalMillis]" }
        require(cancelPollMillis > 0) { "cancelPollMillis must be positive" }
    }

    companion object {
        const val DEFAULT_CANCEL_POLL_MILLIS = 250L
    }
}

/**
 * Per-agent budgets.
 *
 * - Antigravity is launched with `--print-timeout 60m` (AntigravityRuntimeBridge), so its ceiling
 *   must sit above that or the orchestrator would kill a session the bridge still considers valid.
 * - Claude Code is launched with `--max-turns 25` and longest single tool guidance of 15 minutes
 *   (AntigravityRuntimeBridge build guidance), so 45 minutes is a realistic upper bound for one task.
 * - DeepSeek Harness and Goose run the same kind of multi-turn tool loops; they share the CLI budget.
 * - The idle window is uniform: every supported bridge streams deltas/progress while it works, so
 *   ten minutes of complete silence is a reliable "stuck" signal regardless of agent.
 * - Approval waits are capped well below the total budget so a forgotten prompt cannot consume the
 *   whole session; when it expires the tool is denied (fail-closed).
 */
object SessionBudgets {
    const val CLI_TOTAL_MILLIS = 45 * 60_000L
    const val ANTIGRAVITY_TOTAL_MILLIS = 65 * 60_000L
    const val IDLE_MILLIS = 10 * 60_000L
    const val APPROVAL_MILLIS = 5 * 60_000L

    /** Budget for [kind] (null = unknown agent, uses the conservative CLI defaults). */
    fun forAgent(kind: AgentKind?): SessionBudget = when (kind) {
        AgentKind.ANTIGRAVITY -> SessionBudget(ANTIGRAVITY_TOTAL_MILLIS, IDLE_MILLIS, APPROVAL_MILLIS)
        else -> SessionBudget(CLI_TOTAL_MILLIS, IDLE_MILLIS, APPROVAL_MILLIS)
    }
}
