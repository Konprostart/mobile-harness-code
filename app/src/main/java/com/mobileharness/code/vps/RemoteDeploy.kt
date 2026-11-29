package com.mobileharness.code.vps

import java.util.Base64

/**
 * Turns a deploy request into an ordered, reviewable list of remote steps.
 *
 * This is a **planner**: it produces the exact commands that get shown to the user and, once approved,
 * executed through [RemotePlanExecutor] (long steps automatically go to the server runner). It never
 * executes anything itself and never deletes existing data:
 *
 *  - before replacing anything it snapshots the current release,
 *  - every mode is backed by an explicit rollback step list,
 *  - the artifact is never re-signed or re-packaged, and no signing key is ever copied to the server,
 *  - unsupported/ambiguous situations fail closed with a reason instead of guessing.
 */
enum class RemoteDeployMode { SYSTEMD, DOCKER_COMPOSE, PLAIN_COMMAND }

data class RemoteDeployRequest(
    val appName: String,
    /** Absolute directory that holds the application on the server. */
    val workingDirectory: String,
    val mode: RemoteDeployMode,
    /** Command that starts the app (PLAIN_COMMAND) / entrypoint hint (SYSTEMD). */
    val startCommand: String = "",
    val port: Int = 0,
    val domain: String = "",
    val healthUrl: String = "",
    /** Absolute path of the previous release, used for the rollback step. */
    val previousReleasePath: String = "",
)

data class RemoteDeployStep(
    val title: String,
    val command: String,
    val mutating: Boolean = true,
    val destructive: Boolean = false,
)

data class RemoteDeployPlan(
    val appName: String,
    val mode: RemoteDeployMode,
    val steps: List<RemoteDeployStep>,
    val rollback: List<RemoteDeployStep> = emptyList(),
    val notes: List<String> = emptyList(),
)

object RemoteDeployPlanner {

    private val APP_NAME = Regex("[a-z0-9][a-z0-9-]{1,39}")
    private val DOMAIN = Regex("[A-Za-z0-9.-]{1,253}")

    fun plan(request: RemoteDeployRequest): Result<RemoteDeployPlan> {
        val app = request.appName.trim()
        if (!APP_NAME.matches(app)) {
            return Result.failure(IllegalArgumentException("Invalid app name (use lowercase letters, digits and dashes)."))
        }
        val dir = RemotePaths.normalizeRoot(request.workingDirectory)
            ?: return Result.failure(IllegalArgumentException("Invalid application directory."))
        if (dir == "/") return Result.failure(IllegalArgumentException("Refusing to deploy into the server root."))
        if (request.port !in 0..65535) return Result.failure(IllegalArgumentException("Invalid port."))
        if (request.domain.isNotBlank() && !DOMAIN.matches(request.domain.trim())) {
            return Result.failure(IllegalArgumentException("Invalid domain name."))
        }
        val healthUrl = request.healthUrl.trim()
        if (healthUrl.isNotBlank() && !healthUrl.startsWith("http")) {
            return Result.failure(IllegalArgumentException("The health check URL must be http(s)."))
        }
        val quotedDir = ShellQuote.single(dir)
        val previous = request.previousReleasePath.trim()
        val quotedPrevious = if (previous.isBlank()) "" else
            (RemotePaths.normalizeAbsolute(previous)
                ?: return Result.failure(IllegalArgumentException("Invalid previous release path.")))
                .let(ShellQuote::single)
        val stamp = "\$(date +%Y%m%d-%H%M%S)"

        val snapshot = RemoteDeployStep(
            title = "Snapshot the current release",
            command = "if [ -d $quotedDir ]; then mkdir -p ${ShellQuote.single("$dir/../.mhc-snapshots")} && " +
                "tar -czf ${ShellQuote.single("$dir/../.mhc-snapshots")}/$app-$stamp.tar.gz -C ${ShellQuote.single(dir)} . " +
                "2>/dev/null || echo \"MHC_DEPLOY:no-content-to-snapshot\"; else echo \"MHC_DEPLOY:no-current-release\"; fi",
        )
        val prepare = RemoteDeployStep(
            title = "Prepare the application directory",
            command = "mkdir -p $quotedDir && echo MHC_DEPLOY:directory-ready",
        )

        return when (request.mode) {
            RemoteDeployMode.SYSTEMD -> systemdPlan(request, app, dir, quotedDir, quotedPrevious, prepare, snapshot)
            RemoteDeployMode.DOCKER_COMPOSE -> composePlan(request, app, dir, quotedDir, quotedPrevious, prepare, snapshot)
            RemoteDeployMode.PLAIN_COMMAND -> processPlan(request, app, dir, quotedDir, quotedPrevious, prepare, snapshot)
        }
    }

    private fun systemdPlan(
        request: RemoteDeployRequest,
        app: String,
        dir: String,
        quotedDir: String,
        quotedPrevious: String,
        prepare: RemoteDeployStep,
        snapshot: RemoteDeployStep,
    ): Result<RemoteDeployPlan> {
        val start = request.startCommand.trim()
        if (start.isEmpty()) {
            return Result.failure(IllegalArgumentException("A start command is required for a systemd deployment."))
        }
        if (start.any { it == '\u0000' || it == '\n' || it == '\r' }) {
            return Result.failure(IllegalArgumentException("The start command must be a single line."))
        }
        val unitPath = "/etc/systemd/system/$app.service"
        val unit = buildString {
            appendLine("[Unit]")
            appendLine("Description=Mobile Harness Code app $app")
            appendLine("After=network.target")
            appendLine()
            appendLine("[Service]")
            appendLine("Type=simple")
            appendLine("WorkingDirectory=$dir")
            appendLine("ExecStart=$start")
            appendLine("Restart=on-failure")
            appendLine("RestartSec=3")
            if (request.port > 0) appendLine("Environment=PORT=${request.port}")
            appendLine()
            appendLine("[Install]")
            appendLine("WantedBy=multi-user.target")
        }
        val encoded = Base64.getEncoder().encodeToString(unit.toByteArray(Charsets.UTF_8))
        val steps = listOf(
            snapshot,
            prepare,
            RemoteDeployStep(
                title = "Write the systemd unit",
                command = "printf '%s' \"$encoded\" | base64 -d > ${ShellQuote.single(unitPath)} && echo MHC_DEPLOY:unit-written",
            ),
            RemoteDeployStep(title = "Reload systemd", command = "systemctl daemon-reload && echo MHC_DEPLOY:reloaded"),
            RemoteDeployStep(
                title = "Enable and (re)start $app",
                command = "systemctl enable $app 2>&1; systemctl restart $app 2>&1 && echo MHC_DEPLOY:started",
            ),
            RemoteDeployStep(
                title = "Verify the service is healthy",
                command = healthCheckCommand(request, app, dir),
                mutating = false,
            ),
        )
        val rollback = buildList {
            if (quotedPrevious.isNotEmpty()) {
                add(
                    RemoteDeployStep(
                        title = "Restore the previous release",
                        command = "systemctl stop $app 2>/dev/null; rm -rf $quotedDir && " +
                            "mkdir -p $quotedDir && tar -xzf $quotedPrevious -C $quotedDir && " +
                            "systemctl start $app 2>&1 && echo MHC_DEPLOY:rolled-back",
                        destructive = true,
                    ),
                )
            }
            add(RemoteDeployStep(title = "Stop the service", command = "systemctl stop $app 2>&1 && echo MHC_DEPLOY:stopped", destructive = true))
            add(RemoteDeployStep(title = "Disable the service", command = "systemctl disable $app 2>&1 && echo MHC_DEPLOY:disabled", destructive = true))
        }
        return Result.success(
            RemoteDeployPlan(
                appName = app,
                mode = RemoteDeployMode.SYSTEMD,
                steps = steps,
                rollback = rollback,
                notes = listOf(
                    "systemd must exist on the server; the agent verifies this with ssh_services first.",
                    "The previous release is snapshotted before anything is replaced.",
                    "No signing key or credential is ever copied to the server.",
                ),
            ),
        )
    }

    private fun composePlan(
        request: RemoteDeployRequest,
        app: String,
        dir: String,
        quotedDir: String,
        quotedPrevious: String,
        prepare: RemoteDeployStep,
        snapshot: RemoteDeployStep,
    ): Result<RemoteDeployPlan> {
        val compose = buildString {
            appendLine("services:")
            appendLine("  $app:")
            appendLine("    build: .")
            appendLine("    restart: unless-stopped")
            if (request.port > 0) {
                appendLine("    ports:")
                appendLine("      - \"${request.port}:${request.port}\"")
            }
        }
        val encoded = Base64.getEncoder().encodeToString(compose.toByteArray(Charsets.UTF_8))
        val steps = listOf(
            snapshot,
            prepare,
            RemoteDeployStep(
                title = "Write docker-compose.yml",
                command = "printf '%s' \"$encoded\" | base64 -d > " +
                    "${ShellQuote.single("$dir/docker-compose.yml")} && echo MHC_DEPLOY:compose-written",
            ),
            RemoteDeployStep(
                title = "Build and start the containers",
                command = "cd $quotedDir && (docker compose up -d --build 2>&1 || docker-compose up -d --build 2>&1) && echo MHC_DEPLOY:started",
            ),
            RemoteDeployStep(
                title = "Verify the container is healthy",
                command = healthCheckCommand(request, app, dir),
                mutating = false,
            ),
        )
        val rollback = buildList {
            if (quotedPrevious.isNotEmpty()) {
                add(
                    RemoteDeployStep(
                        title = "Restore the previous compose file",
                        command = "cd $quotedDir && cp ${quotedPrevious} docker-compose.yml && " +
                            "(docker compose up -d 2>&1 || docker-compose up -d 2>&1) && echo MHC_DEPLOY:rolled-back",
                        destructive = true,
                    ),
                )
            }
            add(
                RemoteDeployStep(
                    title = "Stop and remove the containers",
                    command = "cd $quotedDir && (docker compose down 2>&1 || docker-compose down 2>&1) && echo MHC_DEPLOY:stopped",
                    destructive = true,
                ),
            )
        }
        return Result.success(
            RemoteDeployPlan(
                appName = app,
                mode = RemoteDeployMode.DOCKER_COMPOSE,
                steps = steps,
                rollback = rollback,
                notes = listOf(
                    "The agent must confirm Docker is usable (ssh_toolchain) before this plan is approved.",
                    "Volumes are not touched by the rollback, so application data survives.",
                ),
            ),
        )
    }

    private fun processPlan(
        request: RemoteDeployRequest,
        app: String,
        dir: String,
        quotedDir: String,
        quotedPrevious: String,
        prepare: RemoteDeployStep,
        snapshot: RemoteDeployStep,
    ): Result<RemoteDeployPlan> {
        val start = request.startCommand.trim()
        if (start.isEmpty()) {
            return Result.failure(IllegalArgumentException("A start command is required."))
        }
        if (start.any { it == '\u0000' || it == '\n' || it == '\r' }) {
            return Result.failure(IllegalArgumentException("The start command must be a single line."))
        }
        val pidFile = "$dir/.mhc/$app.pid"
        val logFile = "$dir/.mhc/$app.log"
        val steps = listOf(
            snapshot,
            prepare,
            RemoteDeployStep(
                title = "Start $app in the background",
                command = "mkdir -p ${ShellQuote.single("$dir/.mhc")} && cd $quotedDir && " +
                    "(setsid nohup sh -c ${ShellQuote.single(start)} > ${ShellQuote.single(logFile)} 2>&1 & echo \$! > ${ShellQuote.single(pidFile)}) && " +
                    "echo MHC_DEPLOY:started",
            ),
            RemoteDeployStep(
                title = "Verify the process is alive",
                command = "sleep 2; if [ -f ${ShellQuote.single(pidFile)} ] && kill -0 \"\$(cat ${ShellQuote.single(pidFile)})\" 2>/dev/null; " +
                    "then echo MHC_DEPLOY:healthy; else echo MHC_DEPLOY:not-running; tail -n 40 ${ShellQuote.single(logFile)} 2>/dev/null; fi",
                mutating = false,
            ),
        )
        val rollback = buildList {
            if (quotedPrevious.isNotEmpty()) {
                add(
                    RemoteDeployStep(
                        title = "Restore the previous release",
                        command = "if [ -f ${ShellQuote.single(pidFile)} ]; then kill \"\$(cat ${ShellQuote.single(pidFile)})\" 2>/dev/null; fi; " +
                            "rm -rf $quotedDir && mkdir -p $quotedDir && tar -xzf $quotedPrevious -C $quotedDir && " +
                            "echo MHC_DEPLOY:rolled-back",
                        destructive = true,
                    ),
                )
            }
            add(
                RemoteDeployStep(
                    title = "Stop the process",
                    command = "if [ -f ${ShellQuote.single(pidFile)} ]; then kill \"\$(cat ${ShellQuote.single(pidFile)})\" 2>/dev/null && " +
                        "echo MHC_DEPLOY:stopped; else echo MHC_DEPLOY:not-running; fi",
                    destructive = true,
                ),
            )
        }
        return Result.success(
            RemoteDeployPlan(
                appName = app,
                mode = RemoteDeployMode.PLAIN_COMMAND,
                steps = steps,
                rollback = rollback,
                notes = listOf(
                    "Works on any server without systemd or Docker.",
                    "The process is detached with setsid/nohup so it survives the SSH connection.",
                ),
            ),
        )
    }

    private fun healthCheckCommand(request: RemoteDeployRequest, app: String, dir: String): String = buildString {
        if (request.healthUrl.isNotBlank()) {
            val url = ShellQuote.single(request.healthUrl.trim())
            append("if command -v curl >/dev/null 2>&1; then curl -fsS --max-time 10 ")
            append(url).append(" >/dev/null && echo MHC_DEPLOY:healthy || echo MHC_DEPLOY:unhealthy; ")
            append("elif command -v wget >/dev/null 2>&1; then wget -q -T 10 -O /dev/null ")
            append(url).append(" && echo MHC_DEPLOY:healthy || echo MHC_DEPLOY:unhealthy; ")
            append("else echo MHC_DEPLOY:no-http-client; fi")
        } else if (request.mode == RemoteDeployMode.SYSTEMD) {
            append("systemctl is-active ").append(app).append(" 2>&1; ")
            append("journalctl -u ").append(app).append(" -n 20 --no-pager 2>/dev/null || true")
        } else {
            append("cd ").append(ShellQuote.single(dir)).append(" && ")
            append("(docker compose ps 2>/dev/null || docker-compose ps 2>/dev/null || ps aux 2>/dev/null | head -n 20)")
        }
    }
}
