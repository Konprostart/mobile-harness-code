package com.mobileharness.code.orchestration

import com.mobileharness.code.model.RuntimeEvent
import com.mobileharness.code.model.ToolRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Minimal seam over ONE runtime-bridge session, so the orchestration execution path can be tested on
 * a plain JVM without Android, PRoot or a real CLI process.
 *
 * The Android layer supplies the implementation
 * ([com.mobileharness.code.runtime.BridgeRuntimeSessionHandle]); this package only depends on the
 * pure [RuntimeEvent] model, exactly like the rest of `orchestration/`.
 */
interface RuntimeSessionHandle {
    /** The bridge's broadcast event stream (already shared by every other collector in the app). */
    val events: Flow<RuntimeEvent>

    /** Launches the real agent session. */
    suspend fun start()

    /** Stops the real agent session (used when the orchestration abandons the run). */
    suspend fun stop()

    /** Delivers the user's decision for one interactive tool-approval prompt. */
    suspend fun respondToApproval(request: ToolRequest, approved: Boolean)
}

/**
 * The five ways one agent session can end. Kept as distinct types so a cancellation, a watchdog
 * expiry, a permission denial and a genuine agent error can never be reported as the same thing.
 */
sealed interface SessionOutcome {
    /** Assistant text streamed before the session ended (may be partial). */
    val text: String

    /** The agent finished normally. */
    data class Completed(override val text: String) : SessionOutcome

    /** The agent (or the bridge) reported a real failure. */
    data class Failed(override val text: String, val reason: String) : SessionOutcome

    /** A budget expired. [idle] distinguishes "went silent" from "ran too long overall". */
    data class TimedOut(override val text: String, val idle: Boolean) : SessionOutcome

    /** The run was cancelled (user stop / orchestration reset / global emergency stop). */
    data class Cancelled(override val text: String) : SessionOutcome

    /** The user refused an interactive tool request, or the approval window expired (fail-closed). */
    data class Denied(override val text: String, val reason: String) : SessionOutcome
}

/** User's answer to one interactive tool-approval prompt. */
enum class ApprovalOutcome { APPROVED, REJECTED, TIMED_OUT }

/**
 * Runs exactly one real CLI-agent session and normalizes the result for the orchestrator.
 *
 * Replaces the v1.26.0 inline implementation, whose single `withTimeoutOrNull(5_000L)` conflated
 * "still working" with "failed". The run loop now enforces three separate limits from
 * [SessionBudget]:
 *
 * 1. a **total** ceiling for the whole session,
 * 2. an **idle watchdog** reset by every event, so a busy agent may take as long as it needs while a
 *    silent one is still detected,
 * 3. a **separate approval window** handled by [requestApproval], so a human decision is never
 *    charged against the agent's work budget.
 *
 * Interactive tool requests are surfaced through [requestApproval] and answered on the *same*
 * session handle that asked. There is no auto-approval: a null handler leaves the prompt unanswered
 * (the session keeps waiting, exactly as before, until its budget expires), an explicit rejection is
 * forwarded to the bridge, and an expired window is forwarded as a rejection.
 *
 * Cancellation is honoured cooperatively through [shouldCancel] (checked at most every
 * `cancelPollMillis`) and structurally through coroutine cancellation. Either way the bridge is
 * stopped on the way out, so no CLI child process is left running in the background.
 */
class RuntimeSessionRunner(
    private val agentId: String,
    private val budget: SessionBudget = SessionBudgets.forAgent(null),
    private val requestApproval: (suspend (ToolRequest) -> ApprovalOutcome)? = null,
    private val shouldCancel: () -> Boolean = { false },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    suspend fun run(handle: RuntimeSessionHandle): SessionOutcome = coroutineScope {
        val text = StringBuilder()
        // UNLIMITED keeps structured events intact even while the run loop is blocked on a human
        // approval decision, so a slow reader can never drop or interleave protocol events.
        val inbox = Channel<RuntimeEvent>(Channel.UNLIMITED)
        var observedSessionId: String? = null
        // UNDISPATCHED subscribes to the bridge's SharedFlow synchronously before the session
        // starts, so the SessionStarted/AssistantDelta stream cannot race the launch below.
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            handle.events.collect { inbox.send(it) }
        }
        var finishedByBridge = false
        try {
            try {
                handle.start()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                finishedByBridge = true
                return@coroutineScope SessionOutcome.Failed(text.toString().trim(), error.message ?: "Agent failed")
            }
            val deadline = clock() + budget.totalMillis
            var lastActivity = clock()
            while (true) {
                if (shouldCancel()) return@coroutineScope SessionOutcome.Cancelled(text.toString().trim())
                val now = clock()
                if (now >= deadline) return@coroutineScope SessionOutcome.TimedOut(text.toString().trim(), idle = false)
                val idleDeadline = lastActivity + budget.idleMillis
                if (now >= idleDeadline) return@coroutineScope SessionOutcome.TimedOut(text.toString().trim(), idle = true)
                val wait = minOf(deadline, idleDeadline) - now
                val slice = minOf(wait, budget.cancelPollMillis)
                val event = withTimeoutOrNull(slice) { inbox.receive() } ?: continue
                lastActivity = clock()
                fun forThisSession(sessionId: String): Boolean =
                    observedSessionId == null || sessionId == observedSessionId
                when (event) {
                    is RuntimeEvent.SessionStarted -> observedSessionId = event.sessionId
                    is RuntimeEvent.AssistantDelta ->
                        if (forThisSession(event.sessionId)) text.append(event.text)
                    is RuntimeEvent.SessionCompleted -> if (forThisSession(event.sessionId)) {
                        finishedByBridge = true
                        return@coroutineScope SessionOutcome.Completed(text.toString().trim())
                    }
                    is RuntimeEvent.SessionFailed -> if (forThisSession(event.sessionId)) {
                        finishedByBridge = true
                        return@coroutineScope SessionOutcome.Failed(
                            text.toString().trim(),
                            event.reason.ifBlank { "Agent reported a failure." },
                        )
                    }
                    is RuntimeEvent.ToolRequested -> if (forThisSession(event.sessionId)) {
                        val delegate = requestApproval ?: continue
                        when (delegate(event.request)) {
                            ApprovalOutcome.APPROVED -> handle.respondToApproval(event.request, true)
                            ApprovalOutcome.REJECTED -> {
                                handle.respondToApproval(event.request, false)
                                return@coroutineScope SessionOutcome.Denied(
                                    text.toString().trim(),
                                    "You rejected the \"${event.request.toolName}\" request.",
                                )
                            }
                            ApprovalOutcome.TIMED_OUT -> {
                                handle.respondToApproval(event.request, false)
                                return@coroutineScope SessionOutcome.Denied(
                                    text.toString().trim(),
                                    "The approval request for \"${event.request.toolName}\" expired without an answer.",
                                )
                            }
                        }
                        // A human decision must not consume the agent's idle budget.
                        lastActivity = clock()
                    }
                    else -> Unit
                }
            }
            @Suppress("UNREACHABLE_CODE")
            SessionOutcome.Cancelled(text.toString().trim())
        } finally {
            collector.cancel()
            if (!finishedByBridge) {
                // Never leave a CLI child process behind: stop the bridge that owned this session.
                withContext(NonCancellable) { runCatching { handle.stop() } }
            }
        }
    }

    /** The agent this runner drives (used for reporting only; never a secret). */
    fun agent(): String = agentId
}

/** Normalizes a [SessionOutcome] for the orchestrator, keeping the five results distinguishable. */
fun SessionOutcome.toAgentExecution(agentId: String): AgentExecution = when (this) {
    is SessionOutcome.Completed -> AgentExecution(agentId, true, text)
    is SessionOutcome.Failed -> AgentExecution(agentId, false, text, reason)
    is SessionOutcome.TimedOut -> AgentExecution(
        agentId,
        false,
        text,
        if (idle) {
            "Agent went silent and was stopped by the idle watchdog."
        } else {
            "Agent exceeded the total task time budget and was stopped."
        },
    )
    is SessionOutcome.Cancelled -> AgentExecution(agentId, false, text, "Agent session was cancelled.")
    is SessionOutcome.Denied -> AgentExecution(agentId, false, text, reason)
}
