package com.mobileharness.code.vps

import java.util.Base64

/**
 * Server-side runner for long-running, network-resilient tasks.
 *
 * The phone is a fragile control plane: it can lose connectivity, be backgrounded or be killed by
 * Android. For long operations (installs, migrations, big backups) the reliable design is to run
 * the work *on the VPS* under `setsid`/`nohup`, so it survives SSH disconnects, and let the phone
 * later reconnect and read the log/state. The runner is a single, dependency-free POSIX `sh`
 * script that executes a manifest (one command per line) with per-step checkpoints and a cancel
 * flag — idempotent (a completed step is never re-run) and stoppable without killing the server.
 *
 * Nothing here is an agent: it only *executes* commands the user already approved through the app's
 * plan/approval flow. The manifest is the exact list of approved commands, transferred base64-encoded
 * so newlines survive the SSH `exec` channel.
 */
object ServerRunnerScript {

    const val RUNNER_PATH = "/root/.mhc-runner/runner.sh"
    const val TASKS_ROOT = "/root/.mhc-runner/tasks"

    /** The embedded runner script (POSIX sh; no external dependencies beyond a shell). */
    val SCRIPT: String = """
        #!/bin/sh
        # mhc-runner: checkpointed, idempotent manifest executor (Mobile Harness Code).
        # Usage: runner.sh <task_dir>
        #   <task_dir>/manifest   - one command per line (base64-decoded by the app first)
        #   <task_dir>/state      - completed step numbers (one per line)
        #   <task_dir>/cancel     - presence of this file stops the run at the next step boundary
        #   <task_dir>/run.log    - append-only output
        TASK_DIR="${'$'}{1:?task dir required}"
        MANIFEST="${'$'}TASK_DIR/manifest"
        STATE="${'$'}TASK_DIR/state"
        CANCEL="${'$'}TASK_DIR/cancel"
        LOG="${'$'}TASK_DIR/run.log"
        mkdir -p "${'$'}TASK_DIR"
        [ -f "${'$'}STATE" ] || : > "${'$'}STATE"
        n=0
        while IFS= read -r cmd || [ -n "${'$'}cmd" ]; do
          n=${'$'}((n+1))
          if grep -qx "${'$'}n" "${'$'}STATE" 2>/dev/null; then continue; fi
          if [ -f "${'$'}CANCEL" ]; then echo "[mhc] cancelled at step ${'$'}n" >> "${'$'}LOG"; exit 130; fi
          echo "[mhc] step ${'$'}n start" >> "${'$'}LOG"
          ( eval "${'$'}cmd" ) >> "${'$'}LOG" 2>&1
          rc=${'$'}?
          if [ "${'$'}rc" -eq 0 ]; then
            echo "${'$'}n" >> "${'$'}STATE"
            echo "[mhc] step ${'$'}n ok" >> "${'$'}LOG"
          else
            echo "[mhc] step ${'$'}n failed rc=${'$'}rc" >> "${'$'}LOG"
            exit "${'$'}rc"
          fi
        done < "${'$'}MANIFEST"
        echo "[mhc] done" >> "${'$'}LOG"
    """.trimIndent()

    /** Single command that installs (or refreshes) the runner script on the server. */
    fun deployCommand(): String {
        val b64 = Base64.getEncoder().encodeToString(SCRIPT.toByteArray(Charsets.UTF_8))
        return "mkdir -p /root/.mhc-runner && printf '%s' \"$b64\" | base64 -d > $RUNNER_PATH && chmod +x $RUNNER_PATH && $RUNNER_PATH --self-test 2>/dev/null; echo deployed"
    }

    /** Writes a base64-decoded manifest (one command per line) for [taskId]. */
    fun writeManifestCommand(taskId: String, commands: List<String>): String {
        val manifest = commands.joinToString("\n") { it.trim() }
        val b64 = Base64.getEncoder().encodeToString(manifest.toByteArray(Charsets.UTF_8))
        return "mkdir -p $TASKS_ROOT/$taskId && printf '%s' \"$b64\" | base64 -d > $TASKS_ROOT/$taskId/manifest && echo manifest-written"
    }

    /** Launches the runner detached so it survives the SSH disconnect. */
    fun launchCommand(taskId: String): String =
        "setsid nohup sh $RUNNER_PATH $TASKS_ROOT/$taskId >/dev/null 2>&1 & echo launched"

    fun statusCommand(taskId: String): String =
        "{ test -f $TASKS_ROOT/$taskId/state && echo state: && cat $TASKS_ROOT/$taskId/state; } ; echo --- ; tail -n 20 $TASKS_ROOT/$taskId/run.log 2>/dev/null"

    fun logCommand(taskId: String, lines: Int = 100): String =
        "tail -n ${lines.coerceIn(1, 500)} -- $TASKS_ROOT/$taskId/run.log 2>/dev/null"

    fun cancelCommand(taskId: String): String = "touch $TASKS_ROOT/$taskId/cancel && echo cancel-requested"

    /** Sanitizes a task id to a short slug so it can never escape the tasks directory. */
    fun sanitizeTaskId(raw: String): String? {
        val id = raw.trim()
        if (id.isEmpty() || id.length > 128) return null
        if (!id.matches(Regex("[A-Za-z0-9._-]+"))) return null
        return id
    }
}
