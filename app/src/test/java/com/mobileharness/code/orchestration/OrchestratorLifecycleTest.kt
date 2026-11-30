package com.mobileharness.code.orchestration

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F0: pins the lifecycle contracts of [OrchestratorEngine], [FileLockRegistry] and
 * [AgentMessageBus].
 *
 * The classes themselves already behave correctly; these tests exist to prove that state DOES
 * survive across steps *when the same engine instance drives them*, and that a freshly constructed
 * engine starts clean. That is exactly what the Android layer must preserve (F1-8) and what it
 * currently breaks by rebuilding the engine per step.
 */
class OrchestratorLifecycleTest {

    private class RecordingExecutor(
        override val agentId: String,
        private val output: String = "done",
    ) : AgentExecutor {
        val calls = mutableListOf<String>()
        override suspend fun execute(task: OrchestrationTask, context: ExecutionContext): AgentExecution {
            calls += task.id
            return AgentExecution(agentId, true, output)
        }
    }

    @Test
    fun lockRegistry_isSharedByEngineAndRunner_soLocksSurviveAcrossSteps() = runBlocking {
        val taskA = OrchestrationTask(id = "a", title = "Write A", description = "", lockPaths = listOf("src/A.kt"))
        val taskB = OrchestrationTask(id = "b", title = "Write B", description = "", lockPaths = listOf("src/A.kt"))
        val engine = OrchestratorEngine(listOf(taskA, taskB))
        val executor = RecordingExecutor(AgentIds.SIDEKICK)
        // Deliberately pass the SAME engine to both steps: the runner must default to the engine's
        // own lock registry (AgentExecutor.kt OrchestratorRunner defaults).
        val runner = OrchestratorRunner(engine, mapOf(AgentIds.SIDEKICK to executor), profiles = listOf(AgentProfile(AgentIds.SIDEKICK, emptySet())))

        // A different owner holds the path between the two steps, simulating a concurrent agent.
        engine.lockRegistry().acquire("src/A.kt", "external-agent")

        val first = runner.step(ExecutionContext(goal = "g"))
        assertFalse(first.success)
        assertEquals(TaskStatus.BLOCKED, engine.task("a")!!.status)
        assertTrue(first.error.contains("lock conflict"))

        // The registry is still the same instance and still reports the holder.
        assertEquals("external-agent", engine.lockRegistry().owner("src/A.kt"))
    }

    @Test
    fun newEngineStartsWithEmptyLocksAndBus() {
        val first = OrchestratorEngine(listOf(OrchestrationTask(id = "a", title = "A", description = "")))
        first.lockRegistry().acquire("src/A.kt", "claude")
        first.messageBus().register(AgentIds.CLAUDE_CODE)
        first.messageBus().post(AgentMessage(fromAgentId = AgentIds.CLAUDE_CODE, toAgentId = null, kind = "result", body = "x"))

        val second = OrchestratorEngine(listOf(OrchestrationTask(id = "a", title = "A", description = "")))

        assertFalse(second.lockRegistry().isLocked("src/A.kt"))
        assertTrue(second.messageBus().pending(AgentIds.CLAUDE_CODE).isEmpty())
        // ...which is precisely why rebuilding the engine per step discards orchestration state.
    }

    @Test
    fun messageBus_retainsMessagesAcrossStepsOnSameEngine() = runBlocking {
        val taskA = OrchestrationTask(id = "a", title = "A", description = "")
        val taskB = OrchestrationTask(id = "b", title = "B", description = "")
        val engine = OrchestratorEngine(listOf(taskA, taskB))
        engine.messageBus().register(AgentIds.SIDEKICK)
        val runner = OrchestratorRunner(
            engine,
            mapOf(AgentIds.SIDEKICK to RecordingExecutor(AgentIds.SIDEKICK)),
            profiles = listOf(AgentProfile(AgentIds.SIDEKICK, emptySet())),
        )

        runner.step(ExecutionContext(goal = "g"))
        runner.step(ExecutionContext(goal = "g"))

        val messages = engine.messageBus().deliver(AgentIds.SIDEKICK)
        assertEquals(2, messages.size)
        assertTrue(messages.all { it.kind == "result" })
    }

    @Test
    fun runnerPostsExactlyOneResultPerSucceededStep() = runBlocking {
        val engine = OrchestratorEngine(listOf(OrchestrationTask(id = "a", title = "A", description = "")))
        engine.messageBus().register(AgentIds.SIDEKICK)
        val runner = OrchestratorRunner(
            engine,
            mapOf(AgentIds.SIDEKICK to RecordingExecutor(AgentIds.SIDEKICK)),
            profiles = listOf(AgentProfile(AgentIds.SIDEKICK, emptySet())),
        )

        runner.step(ExecutionContext(goal = "g"))

        assertEquals(1, engine.messageBus().pending(AgentIds.SIDEKICK).size)
    }

    // --- F1-9: snapshot reports the real active agents ---------------------------

    @Test
    fun snapshot_derivesRunningAgentIdsFromRunningTasks() {
        val engine = OrchestratorEngine(
            listOf(
                OrchestrationTask(id = "a", title = "A", description = "", status = TaskStatus.RUNNING, assignedAgentId = AgentIds.CLAUDE_CODE),
                OrchestrationTask(id = "b", title = "B", description = "", status = TaskStatus.RUNNING, assignedAgentId = AgentIds.GOOSE),
                OrchestrationTask(id = "c", title = "C", description = "", status = TaskStatus.PENDING),
            ),
        )

        assertEquals(setOf(AgentIds.CLAUDE_CODE, AgentIds.GOOSE), engine.snapshot().runningAgentIds)
        assertEquals(setOf(AgentIds.CLAUDE_CODE, AgentIds.GOOSE), engine.runningAgents())
    }

    @Test
    fun snapshot_isEmptyAfterTheTaskCompletes() = runBlocking {
        val engine = OrchestratorEngine(listOf(OrchestrationTask(id = "a", title = "A", description = "")))
        val runner = OrchestratorRunner(
            engine,
            mapOf(AgentIds.SIDEKICK to RecordingExecutor(AgentIds.SIDEKICK)),
            profiles = listOf(AgentProfile(AgentIds.SIDEKICK, emptySet())),
        )

        runner.step(ExecutionContext(goal = "g"))

        assertTrue(engine.snapshot().runningAgentIds.isEmpty())
    }

    @Test
    fun runner_reportsLiveAgentActivityDuringAndAfterTheStep() = runBlocking {
        val events = mutableListOf<Triple<String, String, Boolean>>()
        val engine = OrchestratorEngine(listOf(OrchestrationTask(id = "a", title = "A", description = "")))
        val runner = OrchestratorRunner(
            engine,
            mapOf(AgentIds.SIDEKICK to RecordingExecutor(AgentIds.SIDEKICK)),
            profiles = listOf(AgentProfile(AgentIds.SIDEKICK, emptySet())),
            onAgentActivity = { taskId, agentId, active -> events += Triple(taskId, agentId, active) },
        )

        runner.step(ExecutionContext(goal = "g"))

        assertEquals(
            listOf(
                Triple("a", AgentIds.SIDEKICK, true),
                Triple("a", AgentIds.SIDEKICK, false),
            ),
            events,
        )
    }

    @Test
    fun runner_marksCancelledStepFailedInsteadOfLeavingItRunning() = runBlocking {
        val engine = OrchestratorEngine(listOf(OrchestrationTask(id = "a", title = "A", description = "")))
        val hanging = object : AgentExecutor {
            override val agentId: String = AgentIds.SIDEKICK
            override suspend fun execute(task: OrchestrationTask, context: ExecutionContext): AgentExecution {
                kotlinx.coroutines.delay(60_000)
                return AgentExecution(agentId, true, "never")
            }
        }
        val runner = OrchestratorRunner(
            engine,
            mapOf(AgentIds.SIDEKICK to hanging),
            profiles = listOf(AgentProfile(AgentIds.SIDEKICK, emptySet())),
        )

        val job = launch { runner.step(ExecutionContext(goal = "g")) }
        delay(80)
        job.cancel()
        job.join()

        assertEquals(TaskStatus.FAILED, engine.task("a")!!.status)
    }

    // --- F1-13: first-fit assignment is deliberately unchanged -------------------

    /**
     * Documents the current assignment policy so a later phase changes it deliberately: with the
     * default profile list, `<code>` is granted to Claude Code because it appears first, and
     * DeepSeek Harness never receives a default-plan task. F1 must not change this.
     */
    @Test
    fun assignment_firstFitPolicyIsUnchanged() {
        // The orchestrator runner assigns exactly ONE ready task per step, so each default-plan
        // phase is resolved against the full profile list and always lands on the first capable
        // profile (Claude Code). DeepSeek Harness never receives a default-plan task.
        val ready = listOf(
            OrchestrationTask(id = "plan", title = "Plan", description = "", requiredCapability = AgentCapability.PLAN),
            OrchestrationTask(id = "implement", title = "Implement", description = "", requiredCapability = AgentCapability.CODE),
            OrchestrationTask(id = "test", title = "Test", description = "", requiredCapability = AgentCapability.TEST),
            OrchestrationTask(id = "review", title = "Review", description = "", requiredCapability = AgentCapability.REVIEW),
        )
        ready.forEach { task ->
            val (assignments, unassigned) = AgentAssignment.assign(listOf(task), DefaultAgentProfiles.PROFILES)
            assertTrue(unassigned.isEmpty())
            assertEquals(AgentIds.CLAUDE_CODE, assignments.single().agentId)
        }
    }

    /**
     * Also documents the (deliberately unchanged) batch shape: within ONE assign() call each chosen
     * agent is removed from the pool, so a batch spreads over the list in order. The orchestrator
     * never calls it that way, but the behaviour must stay as documented for later phases.
     */
    @Test
    fun assignment_batchSpreadsAcrossProfilesInOrder() {
        val ready = listOf(
            OrchestrationTask(id = "a", title = "A", description = "", requiredCapability = AgentCapability.CODE),
            OrchestrationTask(id = "b", title = "B", description = "", requiredCapability = AgentCapability.CODE),
        )
        val (assignments, _) = AgentAssignment.assign(ready, DefaultAgentProfiles.PROFILES)
        assertEquals(
            listOf(AgentIds.CLAUDE_CODE, AgentIds.DEEPSEEK_HARNESS),
            assignments.map { it.agentId },
        )
    }

    @Test
    fun engineTasksAreTheAuthorityForPersistence() = runBlocking {
        val engine = OrchestratorEngine(listOf(OrchestrationTask(id = "a", title = "A", description = "")))
        val runner = OrchestratorRunner(
            engine,
            mapOf(AgentIds.SIDEKICK to RecordingExecutor(AgentIds.SIDEKICK, output = "shipped")),
            profiles = listOf(AgentProfile(AgentIds.SIDEKICK, emptySet())),
        )

        runner.step(ExecutionContext(goal = "g"))

        assertEquals(TaskStatus.SUCCEEDED, engine.tasks().single().status)
        assertEquals("shipped", engine.tasks().single().result)
    }
}
