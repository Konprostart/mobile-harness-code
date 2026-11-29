package com.mobileharness.code.vps

import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * A long-running job that actually runs **on the VPS**, not on the phone.
 *
 * The phone is a fragile control plane: it can lose connectivity, be backgrounded or killed by
 * Android. A regular SSH `exec` is therefore unsuitable for anything that takes minutes (installs,
 * builds, migrations, backups): the connection dies and the work dies with it. A [RemoteTask] is
 * instead handed to [ServerRunnerScript], which runs detached under `setsid`/`nohup` on the server
 * with per-step checkpoints. The record kept here is only the *observation* state: which task, on
 * which server, which steps were approved, and the last status/log the phone managed to read.
 *
 * Because the record is persisted, a fresh app process can open it, poll the server again and
 * continue where it left off — the work itself never depended on the phone staying alive.
 */
enum class RemoteTaskStatus { PENDING, LAUNCHING, RUNNING, SUCCEEDED, FAILED, CANCELLED, UNKNOWN }

data class RemoteTask(
    val taskId: String = newTaskId(),
    val profileId: String,
    val title: String,
    /** The exact, user-approved commands, in order (one manifest line each). */
    val steps: List<String> = emptyList(),
    val status: RemoteTaskStatus = RemoteTaskStatus.PENDING,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
    /** 1-based indices of steps the server reported as completed. */
    val completedSteps: List<Int> = emptyList(),
    /** Highest 1-based step index the server has started. */
    val startedSteps: Int = 0,
    val logTail: String = "",
    val lastError: String = "",
    /** `true` when the work is owned by the server and does not need the phone to stay alive. */
    val runsOnServer: Boolean = true,
) {
    val totalSteps: Int get() = steps.size

    fun isTerminal(): Boolean = status in setOf(
        RemoteTaskStatus.SUCCEEDED,
        RemoteTaskStatus.FAILED,
        RemoteTaskStatus.CANCELLED,
    )

    fun toJson(): JSONObject = JSONObject()
        .put("taskId", taskId)
        .put("profileId", profileId)
        .put("title", title)
        .put("steps", JSONArray().apply { steps.forEach { put(it) } })
        .put("status", status.name)
        .put("createdAtMillis", createdAtMillis)
        .put("updatedAtMillis", updatedAtMillis)
        .put("completedSteps", JSONArray().apply { completedSteps.forEach { put(it) } })
        .put("startedSteps", startedSteps)
        .put("logTail", logTail)
        .put("lastError", lastError)
        .put("runsOnServer", runsOnServer)

    companion object {
        /** Unguessable, filesystem-safe task id. */
        fun newTaskId(): String = "t" + UUID.randomUUID().toString().replace("-", "").take(20)

        fun fromJson(json: JSONObject): RemoteTask = RemoteTask(
            taskId = json.optString("taskId").ifBlank { newTaskId() },
            profileId = json.optString("profileId"),
            title = json.optString("title"),
            steps = buildList {
                val array = json.optJSONArray("steps") ?: return@buildList
                for (i in 0 until array.length()) add(array.optString(i))
            },
            status = runCatching { RemoteTaskStatus.valueOf(json.optString("status")) }
                .getOrDefault(RemoteTaskStatus.UNKNOWN),
            createdAtMillis = json.optLong("createdAtMillis", System.currentTimeMillis()),
            updatedAtMillis = json.optLong("updatedAtMillis", System.currentTimeMillis()),
            completedSteps = buildList {
                val array = json.optJSONArray("completedSteps") ?: return@buildList
                for (i in 0 until array.length()) add(array.optInt(i))
            },
            startedSteps = json.optInt("startedSteps", 0),
            logTail = json.optString("logTail"),
            lastError = json.optString("lastError"),
            runsOnServer = json.optBoolean("runsOnServer", true),
        )
    }
}

/** File-backed journal of server tasks; one JSON per task under `filesDir/vps/tasks/`. */
class RemoteTaskStore(filesDir: File) {
    private val directory: File = File(filesDir, "vps/tasks").apply { mkdirs() }
    private val monitor = Any()

    fun save(task: RemoteTask) = synchronized(monitor) {
        val target = fileFor(task.taskId)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(task.toJson().toString())
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    }

    fun load(taskId: String): RemoteTask? = synchronized(monitor) {
        val file = fileFor(taskId)
        if (!file.isFile) return@synchronized null
        runCatching { RemoteTask.fromJson(JSONObject(file.readText())) }.getOrNull()
    }

    fun recent(limit: Int = 20): List<RemoteTask> = synchronized(monitor) {
        directory.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull { f -> runCatching { RemoteTask.fromJson(JSONObject(f.readText())) }.getOrNull() }
            .sortedByDescending { it.updatedAtMillis }
            .take(limit)
    }

    fun remove(taskId: String) = synchronized(monitor) { fileFor(taskId).delete() }

    fun clear() = synchronized(monitor) { directory.listFiles()?.forEach { it.delete() } }

    private fun fileFor(taskId: String): File = File(directory, "${ServerRunnerScript.sanitizeTaskId(taskId) ?: "invalid"}.json")
}

/**
 * Parses the output of [ServerRunnerScript.statusCommand] non-destructively.
 *
 * The runner writes a small, fixed vocabulary into `run.log`; this parser is the phone-side mirror of
 * it. It never executes anything and never guesses: an unknown or truncated log simply yields
 * [RemoteTaskStatus.UNKNOWN] rather than a false "success".
 */
object RemoteTaskStateParser {

    data class Parsed(
        val status: RemoteTaskStatus,
        val completedSteps: List<Int>,
        val startedSteps: Int,
        val logTail: String,
        val failureDetail: String = "",
    )

    fun parse(output: String, totalSteps: Int): Parsed {
        // The status command emits `marker` --- `state` --- `log`, but the marker line is absent while
        // a task is still running, so the sections shift. Split on the first two separator lines and
        // classify each section by content, so a partially written task directory is never misread.
        val sections = mutableListOf<StringBuilder>()
        sections += StringBuilder()
        var separators = 0
        for (line in output.lines()) {
            if (separators < 2 && line.trim() == "---") {
                separators++
                sections += StringBuilder()
                continue
            }
            sections.last().append(line).append('\n')
        }
        val marker = sections.firstNotNullOfOrNull { section ->
            section.lineSequence().map { it.trim() }
                .firstOrNull { it in setOf("done", "failed", "cancelled") }
        }
        val completed = sections.firstNotNullOfOrNull { section ->
            val lines = section.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            if (lines.isEmpty()) null
            else lines.mapNotNull { it.toIntOrNull() }.takeIf { it.size == lines.size }?.sorted()
        }.orEmpty()
        val logPart = sections.last().toString()

        var started = 0
        var cancelled = false
        var failedInLog = false
        var failureDetail = ""
        var done = false
        for (line in logPart.lines()) {
            val text = line.trim()
            val stepMatch = Regex("""^\[mhc] step (\d+) (start|ok|failed.*)$""").find(text)
            if (stepMatch != null) {
                val index = stepMatch.groupValues[1].toIntOrNull() ?: continue
                started = maxOf(started, index)
                if (stepMatch.groupValues[2].startsWith("failed")) {
                    failedInLog = true
                    failureDetail = text
                }
                continue
            }
            if (text.contains("[mhc] cancelled")) cancelled = true
            if (text == "[mhc] done") done = true
        }

        val allDone = totalSteps > 0 && completed.size >= totalSteps
        val status = when {
            marker == "cancelled" || cancelled -> RemoteTaskStatus.CANCELLED
            marker == "failed" || failedInLog -> RemoteTaskStatus.FAILED
            marker == "done" || (allDone && done) || allDone -> RemoteTaskStatus.SUCCEEDED
            started > 0 -> RemoteTaskStatus.RUNNING
            else -> RemoteTaskStatus.UNKNOWN
        }

        return Parsed(
            status = status,
            completedSteps = completed,
            startedSteps = maxOf(started, completed.maxOrNull() ?: 0),
            logTail = logPart.lineSequence().toList().takeLast(200).joinToString("\n"),
            failureDetail = failureDetail,
        )
    }
}
