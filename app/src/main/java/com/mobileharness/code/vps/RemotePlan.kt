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
 * Executes an approved [RemotePlan] step by step (sequential, phone-friendly). Every step is:
 *   1. skipped if it already SUCCEEDED (idempotency — a re-run never repeats a completed mutation),
 *   2. authorized again through [authorize] (destructive steps always re-ask, fail-closed),
 *   3. run through [runner], and
 *   4. checkpointed through [checkpoint] so progress survives a crash.
 * The plan's [RemotePlanStatus] transitions to SUCCEEDED/FAILED/DENIED deterministically.
 */
class RemotePlanExecutor(
    private val runner: RemoteCommandRunner,
    private val authorize: (RemoteAuthorizationRequest) -> RemoteAuthorization,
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
            when (val auth = authorize(
                RemoteAuthorizationRequest(step.profileId, "plan.${step.id}", step.command, step.mutating, destructive),
            )) {
                is RemoteAuthorization.Denied -> {
                    updatedSteps[index] = step.copy(status = RemoteStepStatus.DENIED, error = auth.reason)
                    denied = true
                    break
                }
                RemoteAuthorization.Allowed -> Unit
            }
            val running = step.copy(status = RemoteStepStatus.RUNNING)
            updatedSteps[index] = running
            current = current.copy(steps = updatedSteps.toList(), updatedAtMillis = System.currentTimeMillis())
            checkpoint(current)

            when (val result = runner.exec(step.profileId, step.command)) {
                is RemoteExecResult.Success -> {
                    val body = (result.stdout + if (result.stderr.isNotBlank()) "\n[stderr]\n" + result.stderr else "").trim()
                    updatedSteps[index] = if (result.exitStatus == 0) {
                        step.copy(status = RemoteStepStatus.SUCCEEDED, output = body.take(8_000), error = "")
                    } else {
                        failed = true
                        step.copy(status = RemoteStepStatus.FAILED, output = body.take(8_000), error = "exit ${result.exitStatus}")
                    }
                }
                is RemoteExecResult.Failure -> {
                    failed = true
                    updatedSteps[index] = step.copy(status = RemoteStepStatus.FAILED, error = result.message)
                }
            }
            current = current.copy(steps = updatedSteps.toList(), updatedAtMillis = System.currentTimeMillis())
            checkpoint(current)
            if (failed) break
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
}
