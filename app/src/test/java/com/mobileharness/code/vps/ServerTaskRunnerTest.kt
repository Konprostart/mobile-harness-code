package com.mobileharness.code.vps

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A tiny simulation of the server side of [ServerRunnerScript]: it recognises the exact commands
 * that runner emits and behaves like the real shell script would (write manifest, launch, report
 * state/log, honour cancel, refuse cleanup while unfinished). No SSH and no real server involved.
 */
private class FakeServer {
    class TaskState {
        var manifest: List<String> = emptyList()
        var running = false
        var finished = false
        var cancelled = false
        var failed = false
        var pollsUntilDone = 1
        var polls = 0
    }

    val tasks = mutableMapOf<String, TaskState>()
    val calls = mutableListOf<String>()
    var deployFails = false
    var manifestFails = false
    var launchFails = false
    var runsOnServer: MutableList<String> = mutableListOf()

    fun runner(): RemoteCommandRunner = RemoteCommandRunner { _, command ->
        calls += command
        when {
            command.contains("echo deployed") ->
                if (deployFails) RemoteExecResult.Success("", "permission denied", 1)
                else RemoteExecResult.Success("deployed\n", "", 0)
            command.contains("manifest-written") -> {
                val id = taskIdOf(command) ?: return@RemoteCommandRunner RemoteExecResult.Failure("bad task")
                if (manifestFails) return@RemoteCommandRunner RemoteExecResult.Success("", "disk full", 1)
                val encoded = Regex("""printf '%s' "([A-Za-z0-9+/=]+)" \| base64 -d > /root/\.mhc-runner/tasks/[^/]+/manifest""")
                    .find(command)?.groupValues?.get(1)
                    ?: return@RemoteCommandRunner RemoteExecResult.Failure("no manifest payload")
                val decoded = String(Base64.getDecoder().decode(encoded))
                val lines = if (decoded.isEmpty()) emptyList() else decoded.lines()
                tasks.getOrPut(id) { TaskState() }.manifest =
                    lines.map { String(Base64.getDecoder().decode(it)) }
                RemoteExecResult.Success("manifest-written\n", "", 0)
            }
            command.contains("echo launched") -> {
                val id = taskIdOf(command) ?: return@RemoteCommandRunner RemoteExecResult.Failure("bad task")
                if (launchFails) return@RemoteCommandRunner RemoteExecResult.Success("", "setsid failed", 1)
                tasks.getOrPut(id) { TaskState() }.running = true
                runsOnServer += id
                RemoteExecResult.Success("launched\n", "", 0)
            }
            command.contains("run.log") -> {
                val id = taskIdOf(command) ?: return@RemoteCommandRunner RemoteExecResult.Failure("bad task")
                val state = tasks[id]
                RemoteExecResult.Success(statusOutput(id, state), "", 0)
            }
            command.contains("echo cancel-requested") -> {
                val id = taskIdOf(command) ?: return@RemoteCommandRunner RemoteExecResult.Failure("bad task")
                tasks[id]?.cancelled = true
                tasks[id]?.finished = true
                RemoteExecResult.Success("cancel-requested\n", "", 0)
            }
            command.contains("not-finished") -> {
                val id = taskIdOf(command)
                val state = tasks[id]
                if (state != null && state.finished) {
                    tasks.remove(id)
                    RemoteExecResult.Success("cleaned\n", "", 0)
                } else {
                    RemoteExecResult.Success("not-finished\n", "", 0)
                }
            }
            command.contains("rm -rf") -> {
                taskIdOf(command)?.let { tasks.remove(it) }
                RemoteExecResult.Success("cleaned\n", "", 0)
            }
            else -> RemoteExecResult.Success("ok", "", 0)
        }
    }

    private fun statusOutput(id: String, state: TaskState?): String {
        if (state == null) return "--- \n\n--- \ntail: cannot open\n"
        state.polls++
        if (state.running && state.polls >= state.pollsUntilDone && !state.cancelled) {
            state.finished = true
        }
        val builder = StringBuilder()
        when {
            state.cancelled -> builder.append("cancelled\n")
            state.finished && state.failed -> builder.append("failed\n")
            state.finished -> builder.append("done\n")
        }
        builder.append("---\n")
        if (state.finished && !state.cancelled) {
            state.manifest.indices.forEach { builder.append(it + 1).append('\n') }
        }
        builder.append("---\n")
        state.manifest.forEachIndexed { index, _ ->
            builder.append("[mhc] step ").append(index + 1).append(" start\n")
            if (state.finished) builder.append("[mhc] step ").append(index + 1).append(" ok\n")
        }
        if (state.cancelled) builder.append("[mhc] cancelled at step 1\n")
        if (state.finished && !state.cancelled) builder.append("[mhc] done\n")
        return builder.toString()
    }

    private fun taskIdOf(command: String): String? =
        Regex("""/tasks/([A-Za-z0-9._-]+)""").find(command)?.groupValues?.get(1)
}

class ServerTaskRunnerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun newRunner(
        server: FakeServer,
        authorize: (RemoteAuthorizationRequest) -> RemoteAuthorization = { RemoteAuthorization.Allowed },
    ): ServerTaskRunner = ServerTaskRunner(
        runner = server.runner(),
        authorize = authorize,
        store = RemoteTaskStore(temp.root),
        pollIntervalMillis = 0,
        sleeper = { },
    )

    @Test
    fun launchDeploysWritesManifestAndStartsDetached() {
        val server = FakeServer()
        val runner = newRunner(server)
        val outcome = runner.launch("p1", "install docker", listOf("apt-get update", "apt-get install -y docker.io"))
        assertTrue(outcome is ServerTaskRunner.LaunchOutcome.Launched)
        val task = (outcome as ServerTaskRunner.LaunchOutcome.Launched).task
        assertEquals(RemoteTaskStatus.RUNNING, task.status)
        assertEquals(2, task.totalSteps)
        assertTrue(task.runsOnServer)
        assertTrue(server.calls.any { it.contains("echo deployed") })
        assertEquals(listOf("apt-get update", "apt-get install -y docker.io"), server.tasks[task.taskId]!!.manifest)
        assertEquals(listOf(task.taskId), server.runsOnServer)
    }

    @Test
    fun launchFailsClosedWhenRunnerCannotBeInstalled() {
        val server = FakeServer().apply { deployFails = true }
        val runner = newRunner(server)
        val outcome = runner.launch("p1", "x", listOf("true"))
        assertTrue(outcome is ServerTaskRunner.LaunchOutcome.Failed)
        assertTrue((outcome as ServerTaskRunner.LaunchOutcome.Failed).message.contains("runner"))
        assertTrue(server.runsOnServer.isEmpty())
    }

    @Test
    fun launchFailsClosedWhenManifestCannotBeWritten() {
        val server = FakeServer().apply { manifestFails = true }
        val outcome = newRunner(server).launch("p1", "x", listOf("true"))
        assertTrue(outcome is ServerTaskRunner.LaunchOutcome.Failed)
        assertTrue(server.runsOnServer.isEmpty())
    }

    @Test
    fun launchRefusesDestructiveCommandUnlessAuthorized() {
        val server = FakeServer()
        val denying = { _: RemoteAuthorizationRequest -> RemoteAuthorization.Denied("needs approval") }
        val outcome = newRunner(server, denying).launch("p1", "wipe", listOf("rm -rf /srv/data"))
        assertTrue(outcome is ServerTaskRunner.LaunchOutcome.Denied)
        assertTrue(server.calls.isEmpty())
    }

    @Test
    fun emptyOrOversizedTasksAreRejected() {
        val runner = newRunner(FakeServer())
        assertTrue(runner.launch("p1", "x", emptyList()) is ServerTaskRunner.LaunchOutcome.Failed)
        assertTrue(runner.launch("", "x", listOf("true")) is ServerTaskRunner.LaunchOutcome.Failed)
        val tooMany = List(RemotePlanBuilder.MAX_STEPS + 1) { "true" }
        assertTrue(runner.launch("p1", "x", tooMany) is ServerTaskRunner.LaunchOutcome.Failed)
    }

    @Test
    fun awaitCompletionPollsUntilSucceeded() {
        val server = FakeServer()
        server.tasks.putIfAbsent("seed", FakeServer.TaskState())
        val runner = newRunner(server)
        val launched = runner.launch("p1", "t", listOf("true")) as ServerTaskRunner.LaunchOutcome.Launched
        server.tasks[launched.task.taskId]!!.pollsUntilDone = 2
        val finished = runner.awaitCompletion(launched.task, timeoutMillis = 5_000)
        assertEquals(RemoteTaskStatus.SUCCEEDED, finished.status)
        assertEquals(listOf(1), finished.completedSteps)
    }

    @Test
    fun cancelMarksTaskCancelledOnServer() {
        val server = FakeServer()
        val runner = newRunner(server)
        val launched = runner.launch("p1", "t", listOf("sleep 100")) as ServerTaskRunner.LaunchOutcome.Launched
        val cancelled = runner.cancel(launched.task)
        assertEquals(RemoteTaskStatus.CANCELLED, cancelled.status)
        assertTrue(server.tasks[launched.task.taskId]?.cancelled == true)
    }

    @Test
    fun refreshNeverDowngradesATerminalState() {
        val store = RemoteTaskStore(temp.root)
        val runner = ServerTaskRunner(
            runner = RemoteCommandRunner { _, _ -> RemoteExecResult.Success("", "", 0) },
            store = store,
            pollIntervalMillis = 0,
            sleeper = { },
        )
        val finished = RemoteTask(profileId = "p1", title = "t", steps = listOf("true"), status = RemoteTaskStatus.SUCCEEDED)
        store.save(finished)
        val refreshed = runner.refresh(finished)
        assertEquals(RemoteTaskStatus.SUCCEEDED, refreshed.status)
    }

    @Test
    fun resumeLoadsPersistedTaskAfterRestart() {
        val server = FakeServer()
        val runner = newRunner(server)
        val launched = runner.launch("p1", "t", listOf("true")) as ServerTaskRunner.LaunchOutcome.Launched
        // Simulate a new app process: a brand-new runner over the same store.
        val restarted = newRunner(server)
        val resumed = restarted.resume(launched.task.taskId)
        assertNotNull(resumed)
        assertEquals(launched.task.taskId, resumed!!.taskId)
    }

    @Test
    fun cleanupOnlyRemovesFinishedTasks() {
        val server = FakeServer()
        val runner = newRunner(server)
        val launched = runner.launch("p1", "t", listOf("true")) as ServerTaskRunner.LaunchOutcome.Launched
        assertFalse(runner.cleanup(launched.task))
        runner.awaitCompletion(launched.task, 5_000)
        assertTrue(runner.cleanup(launched.task))
        assertNull(server.tasks[launched.task.taskId])
    }

    @Test
    fun taskStatusIsUnknownWhenServerHasNoRecord() {
        val runner = newRunner(FakeServer())
        val ghost = RemoteTask(profileId = "p1", title = "gone", steps = listOf("true"))
        val refreshed = runner.refresh(ghost)
        assertEquals(RemoteTaskStatus.UNKNOWN, refreshed.status)
    }
}

class RemotePlanLongStepTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun plan(steps: List<RemotePlanStep>) = RemotePlan(goal = "goal", steps = steps)

    private fun taskRunner(server: FakeServer): ServerTaskRunner = ServerTaskRunner(
        runner = server.runner(),
        authorize = { RemoteAuthorization.Allowed },
        store = RemoteTaskStore(temp.root),
        pollIntervalMillis = 0,
        sleeper = { },
    )

    @Test
    fun longStepIsExecutedOnServerRunnerNotViaShortExec() {
        val server = FakeServer()
        var shortExecCount = 0
        val tasks = taskRunner(server)
        val step = RemotePlanStep(
            profileId = "p1",
            title = "install",
            command = "apt-get install -y docker.io",
            longRunning = true,
        )
        val executor = RemotePlanExecutor(
            runner = RemoteCommandRunner { _, _ -> shortExecCount++; RemoteExecResult.Success("", "", 0) },
            authorize = { RemoteAuthorization.Allowed },
            taskRunner = tasks,
        )
        val result = executor.execute(plan(listOf(step)))
        assertEquals(RemotePlanStatus.SUCCEEDED, result.status)
        assertEquals(RemoteStepStatus.SUCCEEDED, result.steps[0].status)
        assertTrue(result.steps[0].taskId.isNotBlank())
        assertEquals("the long step must not run as a plain ssh exec", 0, shortExecCount)
        assertEquals(listOf("apt-get install -y docker.io"), server.tasks[result.steps[0].taskId]!!.manifest)
    }

    @Test
    fun longStepTimesOutWithoutClaimingSuccess() {
        val server = FakeServer()
        val tasks = taskRunner(server)
        val launched = tasks.launch("p1", "slow", listOf("sleep 1000")) as ServerTaskRunner.LaunchOutcome.Launched
        server.tasks[launched.task.taskId]!!.pollsUntilDone = Int.MAX_VALUE
        val step = RemotePlanStep(
            profileId = "p1",
            title = "slow",
            command = "sleep 1000",
            longRunning = true,
            taskId = launched.task.taskId,
        )
        val executor = RemotePlanExecutor(
            runner = RemoteCommandRunner { _, _ -> RemoteExecResult.Success("", "", 0) },
            authorize = { RemoteAuthorization.Allowed },
            taskRunner = tasks,
            taskTimeoutMillis = 0,
        )
        val result = executor.execute(plan(listOf(step)))
        assertEquals(RemotePlanStatus.FAILED, result.status)
        assertEquals(RemoteStepStatus.RUNNING, result.steps[0].status)
        assertTrue(result.steps[0].error.contains("Still running on the server"))
    }

    @Test
    fun resumedPlanReusesTheExistingServerTask() {
        val server = FakeServer()
        val tasks = taskRunner(server)
        val launched = tasks.launch("p1", "build", listOf("make")) as ServerTaskRunner.LaunchOutcome.Launched
        server.tasks[launched.task.taskId]!!.pollsUntilDone = 1

        val step = RemotePlanStep(
            profileId = "p1",
            title = "build",
            command = "make",
            longRunning = true,
            status = RemoteStepStatus.RUNNING,
            taskId = launched.task.taskId,
        )
        val executor = RemotePlanExecutor(
            runner = RemoteCommandRunner { _, _ -> RemoteExecResult.Success("", "", 0) },
            authorize = { RemoteAuthorization.Allowed },
            taskRunner = tasks,
        )
        val result = executor.execute(plan(listOf(step)))
        assertEquals(RemotePlanStatus.SUCCEEDED, result.status)
        assertEquals(launched.task.taskId, result.steps[0].taskId)
        assertEquals("resume must not launch a second task", 1, server.runsOnServer.size)
    }

    @Test
    fun destructiveStepRunsOnlyWithExplicitApproval() {
        val server = FakeServer()
        var executed = 0
        val step = RemotePlanStep(profileId = "p1", title = "wipe", command = "rm -rf /srv/old", destructive = true)

        val denied = RemotePlanExecutor(
            runner = RemoteCommandRunner { _, _ -> executed++; RemoteExecResult.Success("", "", 0) },
            authorize = { RemoteAuthorization.Allowed },
        ).execute(plan(listOf(step)))
        assertEquals(RemotePlanStatus.FAILED, denied.status)
        assertEquals(RemoteStepStatus.DENIED, denied.steps[0].status)
        assertEquals(0, executed)

        val approved = RemotePlanExecutor(
            runner = RemoteCommandRunner { _, _ -> executed++; RemoteExecResult.Success("", "", 0) },
            authorize = { RemoteAuthorization.Allowed },
            destructiveApproval = { it.id == step.id },
        ).execute(plan(listOf(step)))
        assertEquals(RemotePlanStatus.SUCCEEDED, approved.status)
        assertEquals(1, executed)
        assertEquals(0, server.calls.size)
    }

    @Test
    fun explicitApprovalForOneStepDoesNotApproveAnother() {
        val destructiveA = RemotePlanStep(profileId = "p1", title = "a", command = "rm -rf /srv/a", destructive = true)
        val destructiveB = RemotePlanStep(profileId = "p1", title = "b", command = "rm -rf /srv/b", destructive = true)
        val result = RemotePlanExecutor(
            runner = RemoteCommandRunner { _, _ -> RemoteExecResult.Success("", "", 0) },
            authorize = { RemoteAuthorization.Allowed },
            destructiveApproval = { it.id == destructiveA.id },
        ).execute(plan(listOf(destructiveA, destructiveB)))
        assertEquals(RemotePlanStatus.FAILED, result.status)
        assertEquals(RemoteStepStatus.SUCCEEDED, result.steps[0].status)
        assertEquals(RemoteStepStatus.DENIED, result.steps[1].status)
    }

    @Test
    fun shortAndLongStepsKeepPlanOrder() {
        val server = FakeServer()
        val tasks = taskRunner(server)
        val order = mutableListOf<String>()
        val shortStep = RemotePlanStep(profileId = "p1", title = "short", command = "uptime")
        val longStep = RemotePlanStep(
            profileId = "p1",
            title = "long",
            command = "apt-get install -y curl",
            longRunning = true,
        )
        val tailStep = RemotePlanStep(profileId = "p1", title = "tail", command = "curl --version")
        val executor = RemotePlanExecutor(
            runner = RemoteCommandRunner { _, command -> order += command; RemoteExecResult.Success("ok", "", 0) },
            authorize = { RemoteAuthorization.Allowed },
            taskRunner = tasks,
        )
        val result = executor.execute(plan(listOf(shortStep, longStep, tailStep)))
        assertEquals(RemotePlanStatus.SUCCEEDED, result.status)
        assertEquals(listOf("uptime", "curl --version"), order)
        assertTrue(result.steps[1].taskId.isNotBlank())
    }
}
