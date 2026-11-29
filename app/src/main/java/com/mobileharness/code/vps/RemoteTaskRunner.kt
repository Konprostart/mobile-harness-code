package com.mobileharness.code.vps

/**
 * Launches and observes [RemoteTask]s on a server via [ServerRunnerScript].
 *
 * The split of responsibilities is explicit:
 *  - a **short** command stays on the ordinary SSH `exec` path ([RemoteTools] / [RemotePlanExecutor]);
 *  - anything that may take longer than one SSH round-trip is deployed to the server runner, so it
 *    keeps running while the phone is disconnected, backgrounded or restarted.
 *
 * The runner itself is deliberately dumb: it executes the exact, already-approved manifest lines with
 * per-step checkpoints. This class never generates commands of its own; it only transports the
 * approved ones and reads back status/log. Authorization is injected (the Android layer binds it to
 * the central permission controller), so deploying a task cannot bypass the plan/approval gate.
 */
class ServerTaskRunner(
    private val runner: RemoteCommandRunner,
    private val authorize: (RemoteAuthorizationRequest) -> RemoteAuthorization = { RemoteAuthorization.Allowed },
    private val store: RemoteTaskStore? = null,
    private val homeDir: String = ServerRunnerScript.DEFAULT_HOME,
    private val pollIntervalMillis: Long = 3_000,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) {

    sealed interface LaunchOutcome {
        data class Launched(val task: RemoteTask) : LaunchOutcome
        data class Denied(val reason: String) : LaunchOutcome
        data class Failed(val message: String) : LaunchOutcome
    }

    /** Maximum number of steps a single task manifest may contain. */
    private val maxSteps = RemotePlanBuilder.MAX_STEPS

    /**
     * Deploys the runner (idempotent), writes [commands] as the manifest and starts it detached.
     * The task record is persisted before launch so a crash cannot lose track of server-side work.
     */
    fun launch(profileId: String, title: String, commands: List<String>): LaunchOutcome {
        if (profileId.isBlank()) return LaunchOutcome.Failed("Unknown server.")
        if (commands.isEmpty()) return LaunchOutcome.Failed("The task has no steps.")
        if (commands.size > maxSteps) return LaunchOutcome.Failed("The task has too many steps (max $maxSteps).")
        if (commands.any { it.isBlank() }) return LaunchOutcome.Failed("A task step is empty.")

        // Every step is authorized individually: a destructive line inside an otherwise benign task
        // must not ride along on the approval of its neighbours.
        for (command in commands) {
            val destructive = com.mobileharness.code.permission.DestructiveOpClassifier
                .isDestructive(null, command)
            when (val auth = authorize(RemoteAuthorizationRequest(profileId, "task.step", command, true, destructive))) {
                is RemoteAuthorization.Denied -> return LaunchOutcome.Denied(auth.reason)
                RemoteAuthorization.Allowed -> Unit
            }
        }

        var task = RemoteTask(
            profileId = profileId,
            title = title.ifBlank { "Task" },
            steps = commands,
            status = RemoteTaskStatus.LAUNCHING,
        )
        store?.save(task)

        val deployed = runner.exec(profileId, ServerRunnerScript.deployCommand(homeDir))
        if (deployed !is RemoteExecResult.Success || deployed.exitStatus != 0) {
            return failWith(task, "Could not install the server runner: ${describe(deployed)}")
        }
        val manifest = runner.exec(profileId, ServerRunnerScript.writeManifestCommand(task.taskId, commands, homeDir))
        if (manifest !is RemoteExecResult.Success || manifest.exitStatus != 0) {
            return failWith(task, "Could not write the task manifest: ${describe(manifest)}")
        }
        val launched = runner.exec(profileId, ServerRunnerScript.launchCommand(task.taskId, homeDir))
        if (launched !is RemoteExecResult.Success || launched.exitStatus != 0) {
            return failWith(task, "Could not start the task: ${describe(launched)}")
        }

        task = task.copy(status = RemoteTaskStatus.RUNNING, updatedAtMillis = System.currentTimeMillis())
        store?.save(task)
        return LaunchOutcome.Launched(task)
    }

    /** Re-reads the server-side status/log for [task] and returns the updated record. */
    fun refresh(task: RemoteTask): RemoteTask {
        val output = runner.exec(task.profileId, ServerRunnerScript.statusCommand(task.taskId, homeDir))
        if (output !is RemoteExecResult.Success) {
            return task.copy(
                lastError = "Could not read task status: ${describe(output)}",
                updatedAtMillis = System.currentTimeMillis(),
            ).also { store?.save(it) }
        }
        val parsed = RemoteTaskStateParser.parse(output.stdout, task.totalSteps)
        // Never downgrade a terminal state to UNKNOWN: a missing log must not resurrect finished work.
        val status = if (parsed.status == RemoteTaskStatus.UNKNOWN && task.isTerminal()) task.status else parsed.status
        val updated = task.copy(
            status = status,
            completedSteps = parsed.completedSteps.ifEmpty { task.completedSteps },
            startedSteps = maxOf(task.startedSteps, parsed.startedSteps),
            logTail = parsed.logTail,
            lastError = parsed.failureDetail.ifBlank { task.lastError },
            updatedAtMillis = System.currentTimeMillis(),
        )
        store?.save(updated)
        return updated
    }

    /** Reads the tail of the task log (bounded by the SSH exec limits). */
    fun log(task: RemoteTask, lines: Int = 100): String =
        when (val result = runner.exec(task.profileId, ServerRunnerScript.logCommand(task.taskId, lines, homeDir))) {
            is RemoteExecResult.Success -> result.stdout
            is RemoteExecResult.Failure -> ""
        }

    /** Requests cancellation; the server stops at the next step boundary. */
    fun cancel(task: RemoteTask): RemoteTask {
        val result = runner.exec(task.profileId, ServerRunnerScript.cancelCommand(task.taskId, homeDir))
        if (result !is RemoteExecResult.Success || result.exitStatus != 0) {
            return task.copy(
                lastError = "Could not request cancellation: ${describe(result)}",
                updatedAtMillis = System.currentTimeMillis(),
            ).also { store?.save(it) }
        }
        val cancelled = task.copy(status = RemoteTaskStatus.CANCELLED, updatedAtMillis = System.currentTimeMillis())
        store?.save(cancelled)
        return refresh(cancelled)
    }

    /**
     * Polls the server until [task] reaches a terminal state or [timeoutMillis] elapses. The work
     * itself keeps running on the server regardless of the result, so a timeout is *not* a failure —
     * the caller can persist the task and resume watching later.
     */
    fun awaitCompletion(task: RemoteTask, timeoutMillis: Long = 30 * 60 * 1000L): RemoteTask {
        var current = task
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!current.isTerminal()) {
            if (System.currentTimeMillis() >= deadline) return current
            sleeper(pollIntervalMillis)
            current = refresh(current)
        }
        return current
    }

    /** Removes the server-side task directory once the task is finished. */
    fun cleanup(task: RemoteTask): Boolean {
        val result = runner.exec(
            task.profileId,
            ServerRunnerScript.cleanupCommand(task.taskId, force = task.isTerminal(), homeDir = homeDir),
        )
        return result is RemoteExecResult.Success && result.stdout.contains("cleaned")
    }

    /** Loads a previously persisted task (after an app restart) so watching can resume. */
    fun resume(taskId: String): RemoteTask? = store?.load(taskId)

    fun recentTasks(limit: Int = 20): List<RemoteTask> = store?.recent(limit).orEmpty()

    private fun failWith(task: RemoteTask, message: String): LaunchOutcome {
        val failed = task.copy(
            status = RemoteTaskStatus.FAILED,
            lastError = message,
            updatedAtMillis = System.currentTimeMillis(),
        )
        store?.save(failed)
        return LaunchOutcome.Failed(message)
    }

    private fun describe(result: RemoteExecResult): String = when (result) {
        is RemoteExecResult.Success -> {
            val body = (result.stdout + " " + result.stderr).trim()
            "exit ${result.exitStatus}${if (body.isBlank()) "" else ": " + body.take(300)}"
        }
        is RemoteExecResult.Failure -> result.message
    }
}

/**
 * Decides which plan steps are too long for a single SSH `exec` (60 s / 256 KB) and must therefore be
 * handed to the server runner. The heuristic is intentionally conservative and *additive* to the
 * agent's own `longRunning` flag: a step that looks like an install, build, migration or archive is
 * routed to the runner even if the model forgot to flag it.
 */
object LongRunningHeuristics {

    private val patterns = listOf(
        Regex("""\b(apt-get|apt|dnf|yum|apk|pacman|zypper)\s+(install|upgrade|dist-upgrade|full-upgrade)\b"""),
        Regex("""\b(pip|pip3|npm|yarn|pnpm|composer|bundle|gem|cargo|go)\s+(install|add|get|build)\b"""),
        Regex("""\b(gradle|gradlew|mvn|./gradlew)\b"""),
        Regex("""\bdocker\s+(build|pull|compose\s+(up|build))\b"""),
        Regex("""\b(npm|yarn|pnpm)\s+run\s+build\b"""),
        Regex("""\bgit\s+clone\b"""),
        Regex("""\btar\s+-[a-z]*c"""),
        Regex("""\b(pg_dump|mysqldump|mongodump|rsync)\b"""),
        Regex("""\bmake\b"""),
        Regex("""\bsystemctl\s+(restart|start|enable)\b"""),
        Regex("""\b(docker\s+)?(compose\s+)?pull\b"""),
    )

    /** `true` when [command] is likely to run for longer than one SSH exec round-trip. */
    fun isLikelyLong(command: String): Boolean {
        val text = command.trim()
        if (text.isEmpty()) return false
        if (text.length > 2_000) return true
        if (text.contains('\n')) return true
        return patterns.any { it.containsMatchIn(text) }
    }
}
