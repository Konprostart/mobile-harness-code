package com.mobileharness.code.vps

import java.util.Base64

/**
 * Server-side runner for long-running, network-resilient tasks.
 *
 * The phone is a fragile control plane: it can lose connectivity, be backgrounded or be killed by
 * Android. For long operations (installs, migrations, builds, big backups) the reliable design is to
 * run the work *on the VPS* under `setsid`/`nohup`, so it survives SSH disconnects, and let the phone
 * later reconnect and read the log/state. The runner is a single, dependency-free POSIX `sh` script
 * that executes a manifest with per-step checkpoints and a cancel flag — idempotent (a completed step
 * is never re-run) and stoppable without killing the server.
 *
 * Nothing here is an agent: it only *executes* commands the user already approved through the app's
 * plan/approval flow. Commands are transferred **base64-encoded, one per manifest line**, so a
 * multi-line command (heredoc, `&&` chain, quoted block) survives both the SSH `exec` channel and the
 * line-oriented manifest without any quoting/escaping subtleties.
 */
object ServerRunnerScript {

    const val DEFAULT_HOME = "/root"

    const val RUNNER_PATH = "$DEFAULT_HOME/.mhc-runner/runner.sh"
    const val TASKS_ROOT = "$DEFAULT_HOME/.mhc-runner/tasks"

    /** Directory holding the runner and its tasks for [homeDir]. */
    fun runnerRoot(homeDir: String = DEFAULT_HOME): String = "${homeDir.ifBlank { DEFAULT_HOME }}/.mhc-runner"

    fun tasksRoot(homeDir: String = DEFAULT_HOME): String = "${runnerRoot(homeDir)}/tasks"

    fun runnerPath(homeDir: String = DEFAULT_HOME): String = "${runnerRoot(homeDir)}/runner.sh"

    /** The embedded runner script (POSIX sh; no external dependencies beyond a shell). */
    val SCRIPT: String = """
        #!/bin/sh
        # mhc-runner: checkpointed, idempotent manifest executor (Mobile Harness Code).
        # Usage: runner.sh <task_dir>
        #   <task_dir>/manifest   - one base64-encoded command per line
        #   <task_dir>/state      - completed step numbers (one per line)
        #   <task_dir>/status     - terminal marker: done | failed | cancelled
        #   <task_dir>/cancel     - presence of this file stops the run at the next step boundary
        #   <task_dir>/run.log    - append-only output
        TASK_DIR="${'$'}{1:?task dir required}"
        MANIFEST="${'$'}TASK_DIR/manifest"
        STATE="${'$'}TASK_DIR/state"
        CANCEL="${'$'}TASK_DIR/cancel"
        STATUS="${'$'}TASK_DIR/status"
        LOG="${'$'}TASK_DIR/run.log"
        mkdir -p "${'$'}TASK_DIR" || exit 1
        [ -f "${'$'}STATE" ] || : > "${'$'}STATE"
        n=0
        while IFS= read -r line || [ -n "${'$'}line" ]; do
          n=${'$'}((n+1))
          if grep -qx "${'$'}n" "${'$'}STATE" 2>/dev/null; then continue; fi
          if [ -f "${'$'}CANCEL" ]; then
            echo "[mhc] cancelled at step ${'$'}n" >> "${'$'}LOG"
            echo cancelled > "${'$'}STATUS"
            exit 130
          fi
          cmd=${'$'}(printf '%s' "${'$'}line" | base64 -d 2>/dev/null)
          if [ -z "${'$'}cmd" ]; then
            echo "[mhc] step ${'$'}n failed rc=2 (undecodable manifest line)" >> "${'$'}LOG"
            echo failed > "${'$'}STATUS"
            exit 2
          fi
          echo "[mhc] step ${'$'}n start" >> "${'$'}LOG"
          ( eval "${'$'}cmd" ) >> "${'$'}LOG" 2>&1
          rc=${'$'}?
          if [ "${'$'}rc" -eq 0 ]; then
            echo "${'$'}n" >> "${'$'}STATE"
            echo "[mhc] step ${'$'}n ok" >> "${'$'}LOG"
          else
            echo "[mhc] step ${'$'}n failed rc=${'$'}rc" >> "${'$'}LOG"
            echo failed > "${'$'}STATUS"
            exit "${'$'}rc"
          fi
        done < "${'$'}MANIFEST"
        echo "[mhc] done" >> "${'$'}LOG"
        echo done > "${'$'}STATUS"
        exit 0
    """.trimIndent()

    /**
     * Installs (or refreshes) the runner on the server. Idempotent and verified: the command fails
     * loudly when the write or chmod fails instead of printing a misleading "deployed".
     */
    fun deployCommand(homeDir: String = DEFAULT_HOME): String {
        val b64 = Base64.getEncoder().encodeToString(SCRIPT.toByteArray(Charsets.UTF_8))
        val root = runnerRoot(homeDir)
        val path = runnerPath(homeDir)
        return "mkdir -p $root && printf '%s' \"$b64\" | base64 -d > $path && chmod +x $path && echo deployed"
    }

    /** Writes a base64-encoded manifest (one encoded command per line) for [taskId]. */
    fun writeManifestCommand(
        taskId: String,
        commands: List<String>,
        homeDir: String = DEFAULT_HOME,
    ): String {
        val id = sanitizeTaskId(taskId) ?: return "false"
        val manifest = commands.joinToString("\n") {
            Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8))
        }
        val b64 = Base64.getEncoder().encodeToString(manifest.toByteArray(Charsets.UTF_8))
        val dir = "${tasksRoot(homeDir)}/$id"
        return "mkdir -p $dir && printf '%s' \"$b64\" | base64 -d > $dir/manifest && echo manifest-written"
    }

    /** Launches the runner detached so it survives the SSH disconnect. */
    fun launchCommand(taskId: String, homeDir: String = DEFAULT_HOME): String {
        val id = sanitizeTaskId(taskId) ?: return "false"
        val path = runnerPath(homeDir)
        val dir = "${tasksRoot(homeDir)}/$id"
        return "setsid nohup sh $path $dir >/dev/null 2>&1 & echo launched"
    }

    /** State + status marker + log tail in one round-trip; parsed by [RemoteTaskStateParser]. */
    fun statusCommand(taskId: String, homeDir: String = DEFAULT_HOME): String {
        val id = sanitizeTaskId(taskId) ?: return "false"
        val dir = "${tasksRoot(homeDir)}/$id"
        return "{ test -f $dir/status && cat $dir/status; } 2>/dev/null; echo --- ; " +
            "{ test -f $dir/state && cat $dir/state; } 2>/dev/null; echo --- ; " +
            "tail -n 40 $dir/run.log 2>/dev/null"
    }

    fun logCommand(taskId: String, lines: Int = 100, homeDir: String = DEFAULT_HOME): String {
        val id = sanitizeTaskId(taskId) ?: return "false"
        val count = lines.coerceIn(1, 500)
        return "tail -n $count -- ${tasksRoot(homeDir)}/$id/run.log 2>/dev/null"
    }

    fun cancelCommand(taskId: String, homeDir: String = DEFAULT_HOME): String {
        val id = sanitizeTaskId(taskId) ?: return "false"
        return "touch ${tasksRoot(homeDir)}/$id/cancel && echo cancel-requested"
    }

    /**
     * Removes a *finished* task's directory. The runner writes a `status` marker exactly when it
     * terminates, so a non-forced cleanup cannot delete the workspace of a task that may still be
     * running on the server.
     */
    fun cleanupCommand(taskId: String, force: Boolean = false, homeDir: String = DEFAULT_HOME): String {
        val id = sanitizeTaskId(taskId) ?: return "false"
        val dir = "${tasksRoot(homeDir)}/$id"
        return if (force) {
            "rm -rf $dir && echo cleaned"
        } else {
            "if [ -f $dir/status ]; then rm -rf $dir && echo cleaned; else echo not-finished; fi"
        }
    }

    /** Sanitizes a task id to a short slug so it can never escape the tasks directory. */
    fun sanitizeTaskId(raw: String): String? {
        val id = raw.trim()
        if (id.isEmpty() || id.length > 128) return null
        if (!id.matches(Regex("[A-Za-z0-9._-]+"))) return null
        if (id == "." || id == "..") return null
        return id
    }
}
