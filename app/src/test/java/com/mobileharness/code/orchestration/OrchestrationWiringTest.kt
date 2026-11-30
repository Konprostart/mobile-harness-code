package com.mobileharness.code.orchestration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Wiring guards for the F1 fixes in `MainViewModel`.
 *
 * The execution mechanics themselves are proven on the pure runner
 * ([RuntimeSessionRunnerTest]); what cannot be exercised on a plain JVM is the Android glue that
 * connects a bridge, the orchestration state and the UI. These assertions pin that glue to the
 * source so a future refactor cannot silently:
 *
 * - drop a bridge's event collector (the v1.26.0 Goose bug),
 * - send an orchestration approval to the chat-selected bridge `activeRuntime()`,
 * - write the orchestration approval into the chat's `pendingApproval`,
 * - rebuild the orchestrator engine per step,
 * - hand every agent the one chat-selected provider profile.
 */
class OrchestrationWiringTest {

    private val mainViewModelSource: String by lazy {
        val candidates = listOf(
            "src/main/java/com/mobileharness/code/ui/MainViewModel.kt",
            "app/src/main/java/com/mobileharness/code/ui/MainViewModel.kt",
        )
        val file = candidates.map(::File).firstOrNull { it.isFile }
            ?: error("MainViewModel.kt not found from working dir ${File(".").absolutePath}")
        file.readText()
    }

    /** Body of one member, from its declaration to the next member-level declaration. */
    private fun memberBody(declaration: String): String {
        val start = mainViewModelSource.indexOf(declaration)
        assertTrue("Expected to find `$declaration` in MainViewModel.kt", start >= 0)
        val tail = mainViewModelSource.substring(start + declaration.length)
        val end = Regex("\\n    (?:@|private |internal |public |fun |suspend fun |val |var )")
            .find(tail)?.range?.first ?: tail.length
        return tail.substring(0, end)
    }

    @Test
    fun everyBridgeRegistersExactlyOneEventCollector() {
        // The v1.26.0 bug: Goose had no collector at all, so its approvals never reached the UI.
        listOf("claudeRuntime", "dshRuntime", "antigravityRuntime", "gooseRuntime").forEach { bridge ->
            val occurrences = Regex("$bridge\\.events\\.collect\\(::onRuntimeEvent\\)")
                .findAll(mainViewModelSource).count()
            assertEquals("$bridge must register exactly one onRuntimeEvent collector", 1, occurrences)
        }
    }

    @Test
    fun orchestrationApprovalTargetsTheAskingBridgeNotTheChatSelection() {
        val answer = memberBody("fun answerOrchestrationApproval(approved: Boolean)")
        assertFalse(
            "An orchestration approval must never be delivered to activeRuntime() " +
                "(that is the chat-selected agent and may be a different process).",
            answer.contains("activeRuntime"),
        )
        assertTrue(
            "The orchestration must resolve the bridge that owns the asking agent.",
            mainViewModelSource.contains("private fun bridgeFor(agentId: String)"),
        )
        // The decision is forwarded by the runner through the handle it was given; the ViewModel
        // only completes the waiter.
        assertTrue(answer.contains("orchestrationApprovalWaiter"))
    }

    @Test
    fun orchestrationApprovalNeverWritesTheChatPendingApproval() {
        val await = memberBody("suspend fun awaitOrchestrationApproval(")
        assertFalse(
            "Orchestration must keep its own approval channel; writing ui.copy(pendingApproval = ...) " +
                "would hijack the main chat screen.",
            await.contains("ui.copy(pendingApproval"),
        )
        assertTrue(
            "Orchestration approval must be published on its own state field.",
            await.contains("orchestration.copy(pendingApproval"),
        )
        assertTrue(
            "An expired approval window must be fail-closed (no answer => rejection).",
            await.contains("SessionBudgets.APPROVAL_MILLIS"),
        )
    }

    @Test
    fun orchestratorEngineIsPlanScopedNotPerStep() {
        assertTrue(
            "The engine must be resolved per plan so its FileLockRegistry and AgentMessageBus live " +
                "for the whole plan.",
            mainViewModelSource.contains("private fun engineFor(goal: String, tasks: List<OrchestrationTask>)"),
        )
        assertFalse(
            "A fresh OrchestratorEngine per step silently dropped every lock and message.",
            Regex("OrchestratorEngine\\(current\\.tasks\\)").containsMatchIn(mainViewModelSource),
        )
    }

    @Test
    fun eachAgentResolvesItsOwnProviderProfile() {
        val executors = memberBody("private fun buildOrchestrationExecutors()")
        assertFalse(
            "One shared chat-selected profile must not be handed to every agent.",
            executors.contains("val provider = _state.value.provider"),
        )
        listOf(
            "CLAUDE_CODE",
            "DEEPSEEK_HARNESS",
            "ANTIGRAVITY",
            "GOOSE",
        ).forEach { agent ->
            assertTrue(
                "$agent must launch with its own provider profile",
                executors.contains("providerForAgent(AgentIds.$agent)"),
            )
        }
        assertTrue(
            "Per-agent profiles must come from the existing AppPreferences.loadProvider mechanism.",
            mainViewModelSource.contains("preferences.loadProvider(vault, kind)"),
        )
    }

    @Test
    fun emergencyStopStopsAndBlocksExecution() {
        // New runs must be refused while the kill switch is engaged (fail-closed).
        assertTrue(
            "advanceOrchestration must refuse to start a step while the emergency stop is engaged.",
            mainViewModelSource.contains("if (PermissionController.emergencyStop.engaged)"),
        )
        // The run loop re-checks the switch while a session is in flight.
        assertTrue(
            "The run loop must honour the emergency stop cooperatively.",
            mainViewModelSource.contains("shouldCancel = { PermissionController.emergencyStop.engaged }"),
        )

        val engage = region(
            "fun engageEmergencyStop()",
            "fun releaseEmergencyStop()",
        )
        assertTrue("Engaging must drive the real kill switch.", engage.contains("PermissionController.emergencyStop.engage()"))
        assertTrue("Engaging must stop the orchestration job.", engage.contains("stopOrchestrationRun()"))
        listOf("claudeRuntime", "dshRuntime", "antigravityRuntime", "gooseRuntime").forEach { bridge ->
            assertTrue("Engaging must stop the $bridge session, not just the UI.", engage.contains(bridge))
        }
        assertTrue("Engaging must really stop live sessions.", engage.contains("stopActiveSession()"))

        val release = region("fun releaseEmergencyStop()", "fun answerOrchestrationApproval(")
        assertTrue(
            "Releasing must disengage the same kill switch.",
            release.contains("PermissionController.emergencyStop.disengage()"),
        )
    }

    /** Source between two markers (inclusive of the first, exclusive of the second). */
    private fun region(startMarker: String, endMarker: String): String {
        val start = mainViewModelSource.indexOf(startMarker)
        assertTrue("Expected `$startMarker` in MainViewModel.kt", start >= 0)
        val end = mainViewModelSource.indexOf(endMarker, start + startMarker.length)
        assertTrue("Expected `$endMarker` after `$startMarker`", end > start)
        return mainViewModelSource.substring(start, end)
    }

    @Test
    fun orchestrationStateIsSeparateFromTheChatStateMachine() {
        // Orchestration must not drive the chat's isRunning gate; it has its own `running` flag.
        assertTrue(
            "Orchestration must track its own running flag.",
            Regex("orchestration = (?:ui|it)\\.orchestration\\.copy\\(\\s*running = true")
                .containsMatchIn(mainViewModelSource),
        )
        val stop = memberBody("private fun stopOrchestrationRun()")
        assertFalse(
            "Stopping the orchestration must not touch the chat's running flag.",
            stop.contains("isRunning ="),
        )
        assertTrue(
            "Stopping the orchestration must stop exactly the bridge it was using.",
            stop.contains("bridge.stopActiveSession()"),
        )
        assertTrue(
            "An unanswered approval must resolve as a rejection when the run stops.",
            stop.contains("orchestrationApprovalWaiter?.complete(false)"),
        )
    }
}
