package com.mobileharness.code.vps

import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * Plan-based remote execution.
 *
 * An AI agent produces a [RemotePlan] (a flat, ordered list of [RemotePlanStep]s, each bound to a
 * concrete `profileId`), the user approves the whole plan once, and [RemotePlanExecutor] runs the
 * steps sequentially on the phone. Every step still passes through the authorization gate, so a
 * destructive step is *never* auto-approved even inside an approved plan (fail-closed), and every
 * completed step is checkpointed so a crash or network drop never silently re-runs a step that
 * already mutated a server.
 */

enum class RemotePlanStatus { DRAFT, APPROVED, RUNNING, SUCCEEDED, FAILED, CANCELLED }

enum class RemoteStepStatus { PENDING, RUNNING, SUCCEEDED, FAILED, DENIED, SKIPPED }

/** One concrete, server-bound action in a plan. */
data class RemotePlanStep(
    val id: String = UUID.randomUUID().toString(),
    val profileId: String,
    val title: String,
    val command: String,
    val description: String = "",
    val mutating: Boolean = true,
    val destructive: Boolean = false,
    val status: RemoteStepStatus = RemoteStepStatus.PENDING,
    val output: String = "",
    val error: String = "",
    /**
     * `true` when the step is too long for one SSH `exec` and must run on the server runner. Set by
     * the plan builder from the agent's flag plus [LongRunningHeuristics].
     */
    val longRunning: Boolean = false,
    /** Server task id once the step has been handed to the runner; used to resume after a restart. */
    val taskId: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("profileId", profileId)
        .put("title", title)
        .put("command", command)
        .put("description", description)
        .put("mutating", mutating)
        .put("destructive", destructive)
        .put("status", status.name)
        .put("output", output)
        .put("error", error)
        .put("longRunning", longRunning)
        .put("taskId", taskId)

    companion object {
        fun fromJson(json: JSONObject): RemotePlanStep = RemotePlanStep(
            id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
            profileId = json.optString("profileId"),
            title = json.optString("title"),
            command = json.optString("command"),
            description = json.optString("description"),
            mutating = json.optBoolean("mutating", true),
            destructive = json.optBoolean("destructive", false),
            status = runCatching { RemoteStepStatus.valueOf(json.optString("status")) }
                .getOrDefault(RemoteStepStatus.PENDING),
            output = json.optString("output"),
            error = json.optString("error"),
            longRunning = json.optBoolean("longRunning", false),
            taskId = json.optString("taskId"),
        )
    }
}

/** A multi-server plan. Steps are ordered; each step targets exactly one server. */
data class RemotePlan(
    val id: String = UUID.randomUUID().toString(),
    val goal: String,
    val steps: List<RemotePlanStep> = emptyList(),
    val status: RemotePlanStatus = RemotePlanStatus.DRAFT,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("goal", goal)
        .put("steps", JSONArray().apply { steps.forEach { put(it.toJson()) } })
        .put("status", status.name)
        .put("createdAtMillis", createdAtMillis)
        .put("updatedAtMillis", updatedAtMillis)

    companion object {
        fun fromJson(json: JSONObject): RemotePlan = RemotePlan(
            id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
            goal = json.optString("goal"),
            steps = buildList {
                val arr = json.optJSONArray("steps") ?: return@buildList
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(RemotePlanStep.fromJson(it)) }
            },
            status = runCatching { RemotePlanStatus.valueOf(json.optString("status")) }
                .getOrDefault(RemotePlanStatus.DRAFT),
            createdAtMillis = json.optLong("createdAtMillis"),
            updatedAtMillis = json.optLong("updatedAtMillis"),
        )
    }

    fun targetProfileIds(): Set<String> = steps.map { it.profileId }.toSet()

    fun isDone(): Boolean = status in setOf(RemotePlanStatus.SUCCEEDED, RemotePlanStatus.FAILED, RemotePlanStatus.CANCELLED)
}

/** File-backed journal of remote plans; one JSON per plan under `filesDir/vps/plans/`. */
class RemotePlanStore(private val filesDir: File) {
    private val directory: File = File(filesDir, "vps/plans").apply { mkdirs() }
    private val monitor = Any()

    fun save(plan: RemotePlan) = synchronized(monitor) {
        val target = fileFor(plan.id)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(plan.toJson().toString())
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    }

    fun load(planId: String): RemotePlan? = synchronized(monitor) {
        val file = fileFor(planId)
        if (!file.isFile) return@synchronized null
        runCatching { RemotePlan.fromJson(JSONObject(file.readText())) }.getOrNull()
    }

    fun recent(limit: Int = 20): List<RemotePlan> = synchronized(monitor) {
        directory.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull { f -> runCatching { RemotePlan.fromJson(JSONObject(f.readText())) }.getOrNull() }
            .sortedByDescending { it.updatedAtMillis }
            .take(limit)
    }

    fun remove(planId: String) = synchronized(monitor) { fileFor(planId).delete() }

    fun clear() = synchronized(monitor) { directory.listFiles()?.forEach { it.delete() } }

    private fun fileFor(planId: String): File = File(directory, "$planId.json")
}

/** Result of advancing a single plan step. */
data class RemotePlanStepResult(
    val step: RemotePlanStep,
    val plan: RemotePlan,
)

/**
 * Executes an approved [RemotePlan] step by step. Every step is:
 *   1. skipped if it already SUCCEEDED (idempotency — a re-run never repeats a completed mutation),
 *   2. authorized again through [authorize] (destructive steps always re-ask, fail-closed),
 *   3. run through [runner] — or, when the step is [RemotePlanStep.longRunning] and a [taskRunner] is
 *      configured, handed to the server-side runner so it survives a disconnect,
 *   4. checkpointed through [checkpoint] so progress survives a crash.
 *
 * Destructive steps are denied unless [destructiveApproval] explicitly approves that *concrete* step:
 * the central policy can never auto-approve a destructive action, so the only way past it is the
 * user's own per-step confirmation. That callback defaults to `{ false }`, which keeps the strict
 * fail-closed behaviour for callers that have no confirmation UI.
 *
 * When a long step's status cannot be read back in time the step is left RUNNING (not SUCCEEDED) and
 * the plan finishes as FAILED with an explicit message — the work may still be running on the server
 * and can be resumed later, and nothing is ever reported as done that was not observed.
 */
class RemotePlanExecutor(
    private val runner: RemoteCommandRunner,
    private val authorize: (RemoteAuthorizationRequest) -> RemoteAuthorization,
    private val taskRunner: ServerTaskRunner? = null,
    private val destructiveApproval: (RemotePlanStep) -> Boolean = { false },
    private val taskTimeoutMillis: Long = 30 * 60 * 1000L,
) {
    fun execute(
        plan: RemotePlan,
        checkpoint: (RemotePlan) -> Unit = {},
    ): RemotePlan {
        var current = plan.copy(status = RemotePlanStatus.RUNNING)
        checkpoint(current)
        val updatedSteps = current.steps.toMutableList()
        var failed = false
        var denied = false
        for (index in updatedSteps.indices) {
            val step = updatedSteps[index]
            when (step.status) {
                RemoteStepStatus.SUCCEEDED -> continue
                RemoteStepStatus.FAILED, RemoteStepStatus.DENIED -> {
                    denied = step.status == RemoteStepStatus.DENIED
                    failed = true
                    break
                }
                else -> Unit
            }
            val destructive = step.destructive ||
                com.mobileharness.code.permission.DestructiveOpClassifier.isDestructive(null, step.command)
            if (destructive) {
                if (!destructiveApproval(step)) {
                    updatedSteps[index] = step.copy(
                        status = RemoteStepStatus.DENIED,
                        error = "Destructive operation requires your explicit approval.",
                    )
                    denied = true
                    break
                }
            } else {
                when (val auth = authorize(
                    RemoteAuthorizationRequest(step.profileId, "plan.${step.id}", step.command, step.mutating, false),
                )) {
                    is RemoteAuthorization.Denied -> {
                        updatedSteps[index] = step.copy(status = RemoteStepStatus.DENIED, error = auth.reason)
                        denied = true
                        break
                    }
                    RemoteAuthorization.Allowed -> Unit
                }
            }
            val running = step.copy(status = RemoteStepStatus.RUNNING)
            updatedSteps[index] = running
            current = current.copy(steps = updatedSteps.toList(), updatedAtMillis = System.currentTimeMillis())
            checkpoint(current)

            val outcome = if (step.longRunning && taskRunner != null) {
                runLongStep(step, updatedSteps, index, current, checkpoint) { updated ->
                    current = updated
                }
            } else {
                runShortStep(step, updatedSteps, index)
            }
            current = current.copy(steps = updatedSteps.toList(), updatedAtMillis = System.currentTimeMillis())
            checkpoint(current)
            if (outcome.failed) {
                failed = true
                break
            }
            if (outcome.incomplete) {
                failed = true
                break
            }
        }
        val finalStatus = when {
            denied -> RemotePlanStatus.FAILED
            failed -> RemotePlanStatus.FAILED
            updatedSteps.all { it.status == RemoteStepStatus.SUCCEEDED } -> RemotePlanStatus.SUCCEEDED
            else -> RemotePlanStatus.FAILED
        }
        current = current.copy(status = finalStatus, steps = updatedSteps.toList(), updatedAtMillis = System.currentTimeMillis())
        checkpoint(current)
        return current
    }

    private data class StepOutcome(val failed: Boolean, val incomplete: Boolean = false)

    private fun runShortStep(
        step: RemotePlanStep,
        updatedSteps: MutableList<RemotePlanStep>,
        index: Int,
    ): StepOutcome = when (val result = runner.exec(step.profileId, step.command)) {
        is RemoteExecResult.Success -> {
            val body = (result.stdout + if (result.stderr.isNotBlank()) "\n[stderr]\n" + result.stderr else "").trim()
            if (result.exitStatus == 0) {
                updatedSteps[index] = step.copy(status = RemoteStepStatus.SUCCEEDED, output = body.take(8_000), error = "")
                StepOutcome(failed = false)
            } else {
                updatedSteps[index] = step.copy(status = RemoteStepStatus.FAILED, output = body.take(8_000), error = "exit ${result.exitStatus}")
                StepOutcome(failed = true)
            }
        }
        is RemoteExecResult.Failure -> {
            updatedSteps[index] = step.copy(status = RemoteStepStatus.FAILED, error = result.message)
            StepOutcome(failed = true)
        }
    }

    /**
     * Runs a long step on the server. If the step already carries a [RemotePlanStep.taskId] (for
     * example after an app restart) the existing task is resumed instead of launching a duplicate —
     * that is what makes a plan safe to re-run after a disconnect.
     */
    private fun runLongStep(
        step: RemotePlanStep,
        updatedSteps: MutableList<RemotePlanStep>,
        index: Int,
        plan: RemotePlan,
        checkpoint: (RemotePlan) -> Unit,
        updatePlan: (RemotePlan) -> Unit,
    ): StepOutcome {
        val tasks = taskRunner ?: return StepOutcome(failed = true)

        var task = step.taskId.takeIf { it.isNotBlank() }?.let { tasks.resume(it) }
        if (task == null) {
            when (val launched = tasks.launch(step.profileId, step.title, listOf(step.command))) {
                is ServerTaskRunner.LaunchOutcome.Denied -> {
                    updatedSteps[index] = step.copy(status = RemoteStepStatus.DENIED, error = launched.reason)
                    return StepOutcome(failed = true)
                }
                is ServerTaskRunner.LaunchOutcome.Failed -> {
                    updatedSteps[index] = step.copy(status = RemoteStepStatus.FAILED, error = launched.message)
                    return StepOutcome(failed = true)
                }
                is ServerTaskRunner.LaunchOutcome.Launched -> task = launched.task
            }
        }

        val running = step.copy(status = RemoteStepStatus.RUNNING, taskId = task.taskId)
        updatedSteps[index] = running
        updatePlan(plan.copy(steps = updatedSteps.toList(), updatedAtMillis = System.currentTimeMillis()))
        checkpoint(plan.copy(steps = updatedSteps.toList(), updatedAtMillis = System.currentTimeMillis()))

        val finished = if (task.isTerminal()) tasks.refresh(task) else tasks.awaitCompletion(task, taskTimeoutMillis)
        return when {
            finished.status == RemoteTaskStatus.SUCCEEDED -> {
                updatedSteps[index] = step.copy(
                    status = RemoteStepStatus.SUCCEEDED,
                    taskId = finished.taskId,
                    output = finished.logTail.take(8_000),
                    error = "",
                )
                StepOutcome(failed = false)
            }
            finished.isTerminal() -> {
                updatedSteps[index] = step.copy(
                    status = RemoteStepStatus.FAILED,
                    taskId = finished.taskId,
                    output = finished.logTail.take(8_000),
                    error = if (finished.status == RemoteTaskStatus.CANCELLED) {
                        "Cancelled on the server."
                    } else {
                        finished.lastError.ifBlank { "Task ${finished.taskId} failed on the server." }
                    },
                )
                StepOutcome(failed = true)
            }
            else -> {
                updatedSteps[index] = step.copy(
                    status = RemoteStepStatus.RUNNING,
                    taskId = finished.taskId,
                    output = finished.logTail.take(8_000),
                    error = "Still running on the server as task ${finished.taskId}; open the plan again to resume watching.",
                )
                StepOutcome(failed = false, incomplete = true)
            }
        }
    }
}
